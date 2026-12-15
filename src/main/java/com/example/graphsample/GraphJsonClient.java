package com.example.graphsample;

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
import java.util.function.Function;
import java.util.function.Predicate;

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
     * @return 応答 JSON (整形前)
     * @throws ODataError Graph API がエラーを返した場合
     */
    public String send(RequestInformation request) {
        try (InputStream body = requestAdapter.sendPrimitive(request, ERROR_MAPPING, InputStream.class)) {
            return new String(body.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
     */
    public JsonObject sendForObject(RequestInformation request) {
        return JsonParser.parseString(send(request)).getAsJsonObject();
    }

    /**
     * 一覧 API のページを {@code @odata.nextLink} で順にたどり、各ページの応答を {@code handler} に渡す。
     * {@code handler} が false を返すと、そこで取得をやめる。
     *
     * @param first    1 ページ目のリクエスト
     * @param nextPage 次のページの URL からリクエストを組み立てる関数 (リクエストビルダーの {@code withUrl(...)} を使う)
     * @param handler  ページの応答を受け取る処理。続けるなら true、やめるなら false を返す
     * @throws ODataError Graph API がエラーを返した場合
     */
    public void forEachPage(RequestInformation first, Function<String, RequestInformation> nextPage,
                            Predicate<JsonObject> handler) {
        RequestInformation request = first;
        while (request != null) {
            JsonObject page = sendForObject(request);
            if (!handler.test(page)) {
                return;
            }
            String next = nextLink(page);
            request = next == null ? null : nextPage.apply(next);
        }
    }

    /**
     * 一覧 API の全ページをたどり、{@code value} 配列の要素をすべて返す。
     *
     * @param first    1 ページ目のリクエスト
     * @param nextPage 次のページの URL からリクエストを組み立てる関数 (リクエストビルダーの {@code withUrl(...)} を使う)
     * @return 全ページの {@code value} の要素
     * @throws ODataError Graph API がエラーを返した場合
     */
    public List<JsonObject> listAll(RequestInformation first, Function<String, RequestInformation> nextPage) {
        List<JsonObject> result = new ArrayList<>();
        forEachPage(first, nextPage, page -> {
            page.getAsJsonArray("value").forEach(e -> result.add(e.getAsJsonObject()));
            return true;
        });
        return result;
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
