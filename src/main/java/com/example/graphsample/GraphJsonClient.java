package com.example.graphsample;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.microsoft.graph.models.odataerrors.ODataError;
import com.microsoft.kiota.RequestAdapter;
import com.microsoft.kiota.RequestInformation;
import com.microsoft.kiota.serialization.Parsable;
import com.microsoft.kiota.serialization.ParsableFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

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
     * 一覧の応答から、次のページの URL ({@code @odata.nextLink}) を取り出す。
     *
     * @param page 一覧 API の応答
     * @return 次のページの URL。最後のページなら null
     */
    public static String nextLink(JsonObject page) {
        JsonElement link = page.get("@odata.nextLink");
        return link == null || link.isJsonNull() ? null : link.getAsString();
    }
}
