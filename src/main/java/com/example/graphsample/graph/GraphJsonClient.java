package com.example.graphsample.graph;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.microsoft.graph.models.odataerrors.ODataError;
import com.microsoft.kiota.HttpMethod;
import com.microsoft.kiota.RequestAdapter;
import com.microsoft.kiota.RequestHeaders;
import com.microsoft.kiota.RequestInformation;
import com.microsoft.kiota.serialization.Parsable;
import com.microsoft.kiota.serialization.ParsableFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Graph API を呼び、応答 JSON をそのまま返す共通処理。
 *
 * <p>リクエストの組み立て (URL・クエリ・認証ヘッダー) は SDK のリクエストビルダーに任せ、
 * 応答は SDK のモデルに変換せずに文字列で受け取る。
 * エラー応答 (4xx/5xx) は {@link ODataError} 例外に変換する。
 */
public final class GraphJsonClient {

    /**
     * 列挙型の新しい値 (共有チャネルの {@code shared}、システムメッセージの {@code systemEventMessage} など) を
     * 受け取るための Prefer ヘッダーの値。付けないと {@code unknownFutureValue} として返る。
     */
    public static final String PREFER_INCLUDE_UNKNOWN_ENUM_MEMBERS = "include-unknown-enum-members";

    /** エラー応答 (4xx/5xx) を ODataError 例外に変換する。 */
    private static final HashMap<String, ParsableFactory<? extends Parsable>> ERROR_MAPPING = new HashMap<>();

    static {
        ERROR_MAPPING.put("XXX", ODataError::createFromDiscriminatorValue);
    }

    private final RequestAdapter requestAdapter;

    /**
     * GraphJsonClient を生成する。
     *
     * @param requestAdapter Graph クライアントのリクエストアダプター (接続先と認証の設定済みのもの)
     */
    public GraphJsonClient(RequestAdapter requestAdapter) {
        this.requestAdapter = requestAdapter;
    }

    /**
     * リクエストを送り、応答 JSON をそのまま返す。
     *
     * @param request SDK のリクエストビルダーで組み立てたリクエスト
     * @return 応答 JSON (整形前)。応答の本文が無い場合は空文字
     * @throws ODataError Graph API がエラーを返した場合
     */
    public String send(RequestInformation request) {
        return download(request, body -> new String(body.readAllBytes(), StandardCharsets.UTF_8));
    }

    /**
     * ダウンロードした応答の本体 (ストリーム) を受け取る処理。
     *
     * @param <T> 処理の結果の型
     */
    @FunctionalInterface
    public interface StreamHandler<T> {

        /**
         * 応答の本体を処理する。ストリームは {@link GraphJsonClient#download} が閉じる。
         *
         * @param body 応答の本体
         * @return 処理の結果
         * @throws IOException 読み込み・保存に失敗した場合
         */
        T handle(InputStream body) throws IOException;
    }

    /**
     * リクエストを送り、応答の本体をストリームのまま {@code handler} に渡す (ファイル全体をメモリに読み込まない)。
     * リダイレクト (302) は SDK が自動でたどる。
     *
     * 応答の本文が無い場合 (204 など) は、空のストリームを渡す。
     *
     * @param <T>     処理の結果の型
     * @param request リクエスト (リクエストビルダーで組み立てたもの、または {@link #getRequest(String)})
     * @param handler 応答の本体を処理する関数
     * @return {@code handler} の結果
     * @throws ODataError Graph API がエラーを返した場合
     * @throws UncheckedIOException 読み込み・保存に失敗した場合
     */
    public <T> T download(RequestInformation request, StreamHandler<T> handler) {
        try (InputStream body = requestAdapter.sendPrimitive(request, ERROR_MAPPING, InputStream.class)) {
            return handler.handle(body == null ? InputStream.nullInputStream() : body);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Graph API の URL (応答に含まれる URL など) を GET するリクエストを組み立てる。
     * 本文に貼った画像 ({@code .../hostedContents/{id}/$value}) の取得などに使う。
     *
     * @param url Graph API の URL (接続先クラウドの Graph のホストであること。認証ヘッダーは SDK が付ける)
     * @return GET のリクエスト
     */
    public static RequestInformation getRequest(String url) {
        RequestInformation request = new RequestInformation();
        request.httpMethod = HttpMethod.GET;
        request.setUri(URI.create(url));
        return request;
    }

    /**
     * リクエストを送り、応答 JSON をオブジェクトとして返す。
     *
     * @param request SDK のリクエストビルダーで組み立てたリクエスト
     * @return 応答 JSON
     * @throws ODataError Graph API がエラーを返した場合
     * @throws IllegalStateException 応答が JSON オブジェクトでない場合 (本文が空など)
     */
    public JsonObject sendForObject(RequestInformation request) {
        JsonElement body = JsonParser.parseString(send(request));
        if (!body.isJsonObject()) {
            throw new IllegalStateException("Graph API の応答が JSON オブジェクトではありません (本文が空など)。");
        }
        return body.getAsJsonObject();
    }

    /**
     * 一覧 API のページを {@code @odata.nextLink} で順にたどり、各ページの応答を {@code handler} に渡す。
     * {@code handler} が false を返すと、そこで取得をやめる。
     *
     * <p>次のページは {@code @odata.nextLink} の URL (クエリは Graph が引き継いでいる) を GET し、
     * 1 ページ目のリクエストのヘッダー ({@code Prefer} など) をそのまま付ける。
     *
     * @param first   1 ページ目のリクエスト
     * @param handler ページの応答を受け取る処理。続けるなら true、やめるなら false を返す
     * @throws ODataError Graph API がエラーを返した場合
     */
    public void forEachPage(RequestInformation first, Predicate<JsonObject> handler) {
        JsonObject page = sendForObject(first);
        while (handler.test(page)) {
            String next = nextLink(page);
            if (next == null) {
                return; // 最後のページ
            }
            page = sendForObject(nextPageRequest(next, first));
        }
    }

    /**
     * 一覧 API の全ページをたどり、{@code value} 配列の要素をすべて返す。
     * 次のページの扱いは {@link #forEachPage} と同じ。
     *
     * @param first 1 ページ目のリクエスト
     * @return 全ページの {@code value} の要素
     * @throws ODataError Graph API がエラーを返した場合
     */
    public List<JsonObject> listAll(RequestInformation first) {
        List<JsonObject> result = new ArrayList<>();
        forEachPage(first, page -> {
            values(page).forEach(e -> result.add(e.getAsJsonObject()));
            return true;
        });
        return result;
    }

    /**
     * 一覧 API の応答から、{@code value} 配列を取り出す。
     *
     * @param page 一覧 API の応答
     * @return {@code value} 配列
     * @throws IllegalStateException {@code value} 配列が無い場合 (一覧 API の応答ではない)
     */
    public static JsonArray values(JsonObject page) {
        JsonElement value = page.get("value");
        if (value == null || !value.isJsonArray()) {
            throw new IllegalStateException("一覧 API の応答に value 配列がありません。");
        }
        return value.getAsJsonArray();
    }

    /** 次のページのリクエスト ({@code nextLink} の GET に、1 ページ目のリクエストのヘッダーを付けたもの) を組み立てる。 */
    private static RequestInformation nextPageRequest(String nextLink, RequestInformation first) {
        RequestInformation request = getRequest(nextLink);
        first.headers.forEach((name, values) -> values.forEach(value -> request.headers.add(name, value)));
        return request;
    }

    /**
     * 列挙型の新しい値を受け取るための Prefer ヘッダー ({@link #PREFER_INCLUDE_UNKNOWN_ENUM_MEMBERS}) を付ける。
     *
     * @param headers リクエストビルダーの設定のヘッダー
     */
    public static void preferUnknownEnumMembers(RequestHeaders headers) {
        headers.add("Prefer", PREFER_INCLUDE_UNKNOWN_ENUM_MEMBERS);
    }

    /**
     * 応答 JSON のオブジェクトから、文字列のプロパティを取り出す。
     *
     * @param object JSON オブジェクト
     * @param name   プロパティ名
     * @return 値。プロパティが無いか null なら null
     */
    public static String stringOrNull(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    /**
     * 権限がない (403) または見つからない (404) エラーかどうかを返す。
     * 一部の対象 (チャネル・チャットなど) を読めない場合に、スキップして処理を続けるかの判定に使う。
     *
     * @param e Graph API のエラー
     * @return 403 または 404 なら true
     */
    public static boolean isForbiddenOrNotFound(ODataError e) {
        return e.getResponseStatusCode() == 403 || e.getResponseStatusCode() == 404;
    }

    /**
     * Graph API を呼ぶ処理を実行し、権限がない (403)・見つからない (404) 場合は、スキップしたことを表示して空を返す。
     * 一部の対象 (チーム・チャネル・チャットなど) を読めなくても、処理を続けるために使う。
     *
     * @param <T>    処理の結果の型
     * @param target スキップした場合に表示する対象 (例: {@code チャネル 一般 (19:...)})
     * @param call   Graph API を呼ぶ処理
     * @return 処理の結果。403 / 404 でスキップした場合は空
     * @throws ODataError 403 / 404 以外のエラーを Graph API が返した場合
     */
    public static <T> Optional<T> skipIfForbiddenOrNotFound(String target, Supplier<T> call) {
        try {
            return Optional.of(call.get());
        } catch (ODataError e) {
            if (!isForbiddenOrNotFound(e)) {
                throw e;
            }
            warnSkipped(target, describe(e));
            return Optional.empty();
        }
    }

    /**
     * スキップした対象と理由を標準エラー出力に表示する ({@code スキップ: {対象} ({理由})})。
     *
     * @param target 対象 (例: {@code チャネル 一般 (19:...)})
     * @param reason 理由 (例: {@code HTTP 403 Forbidden})
     */
    public static void warnSkipped(String target, String reason) {
        System.err.println("スキップ: " + target + " (" + reason + ")");
    }

    /**
     * 一時的なエラーで取得できなかった対象と、エラーの内容を標準エラー出力に表示する ({@code 失敗: {対象} ({エラー})})。
     *
     * @param target 対象 (例: {@code 添付ファイル 資料.pdf (メッセージ 123)})
     * @param error  エラーの内容 (例: {@code HTTP 500 generalException})
     */
    public static void warnFailed(String target, String error) {
        System.err.println("失敗: " + target + " (" + error + ")");
    }

    /**
     * エラーを表示用の短い文字列にする (例: {@code HTTP 403 Forbidden})。
     *
     * @param e Graph API のエラー
     * @return HTTP ステータスとエラーコード
     */
    public static String describe(ODataError e) {
        String code = e.getError() != null ? e.getError().getCode() : null;
        return "HTTP " + e.getResponseStatusCode() + (code != null ? " " + code : "");
    }

    /**
     * 一覧の応答から、次のページの URL ({@code @odata.nextLink}) を取り出す。
     *
     * @param page 一覧 API の応答
     * @return 次のページの URL。最後のページなら null
     */
    public static String nextLink(JsonObject page) {
        return stringOrNull(page, "@odata.nextLink");
    }
}
