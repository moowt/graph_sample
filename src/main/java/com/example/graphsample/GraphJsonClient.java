package com.example.graphsample;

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
}
