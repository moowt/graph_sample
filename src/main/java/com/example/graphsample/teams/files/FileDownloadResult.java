package com.example.graphsample.teams.files;

import com.example.graphsample.graph.GraphJsonClient;
import com.example.graphsample.storage.FileStorageException;
import com.google.gson.JsonObject;
import com.microsoft.graph.models.odataerrors.ODataError;
import com.microsoft.kiota.ApiException;
import java.io.IOException;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 本文の画像・添付ファイルの取得結果 (出力 JSON の {@code images} / {@code attachments} の各要素) に、
 * 保存できたか ({@code status}) と、保存先 ({@code key} / {@code location})・スキップした理由 ({@code reason})・
 * 失敗の内容 ({@code error}) を書き込む。
 * {@link TeamsImageDownloader} と {@link TeamsAttachmentDownloader} で、値と項目名・失敗の扱いを揃えるためにまとめている。
 *
 * <pre>
 * "status": "saved",   "key": "(保存先の中での相対パス)", "location": "(保存した場所)"
 * "status": "skipped", "reason": "too-large" | "inaccessible" | "not-found" | "unsupported"
 * "status": "failed",  "error": "(失敗の内容。例: HTTP 500 generalException)"
 * </pre>
 *
 * <p>skipped は何度実行しても取得できないもの、failed は一時的なエラーで、再実行すれば取得できる可能性があるもの。
 */
public final class FileDownloadResult {

    private FileDownloadResult() {
    }

    /** 取得結果 ({@code status} の値)。 */
    public enum Status {
        /** 保存した (同じファイルを保存済みで、その結果を使った場合も含む)。 */
        SAVED("saved"),
        /** スキップした (理由は {@link SkipReason})。 */
        SKIPPED("skipped"),
        /** 一時的なエラー (サーバー側のエラー・通信エラーなど) で取得できなかった。 */
        FAILED("failed");

        private final String value;

        Status(String value) {
            this.value = value;
        }

        /**
         * 出力 JSON に書く値を返す。
         *
         * @return 出力 JSON に書く値 ({@code saved} など)
         */
        public String value() {
            return value;
        }
    }

    /** スキップした理由 ({@code reason} の値)。 */
    public enum SkipReason {
        /** 100 MB を超える ({@link TeamsAttachmentDownloader#MAX_SIZE})。 */
        TOO_LARGE("too-large"),
        /** 403。権限がない (添付ファイルでは、ファイルが無い場合も含む)。 */
        INACCESSIBLE("inaccessible"),
        /** 404。見つからない。 */
        NOT_FOUND("not-found"),
        /** 400、または SharePoint / OneDrive 以外へのリンク・ファイル以外 (フォルダーなど) へのリンクなど、取得できないもの。 */
        UNSUPPORTED("unsupported");

        private final String value;

        SkipReason(String value) {
            this.value = value;
        }

        /**
         * 出力 JSON に書く値を返す。
         *
         * @return 出力 JSON に書く値 ({@code too-large} など)
         */
        public String value() {
            return value;
        }

        /**
         * HTTP ステータスから理由を決める。403 は {@link #INACCESSIBLE}、404 は {@link #NOT_FOUND}、400 は {@link #UNSUPPORTED}。
         *
         * @param statusCode HTTP ステータス
         * @return スキップする理由。それ以外のステータス (500 など) は空
         */
        public static Optional<SkipReason> of(int statusCode) {
            return switch (statusCode) {
                case 403 -> Optional.of(INACCESSIBLE);
                case 404 -> Optional.of(NOT_FOUND);
                case 400 -> Optional.of(UNSUPPORTED);
                default -> Optional.empty();
            };
        }
    }

    /**
     * 1 件分の取得処理 (Graph API の呼び出し・ダウンロードと保存) を実行する。失敗した場合は結果に書き込み、空を返す。
     *
     * <ul>
     *   <li>403 / 404 / 400: スキップ ({@link SkipReason#of})</li>
     *   <li>それ以外の Graph API のエラー (500 など)・通信エラー・ダウンロード中の読み込みの失敗: 失敗 ({@code failed})。
     *       ほかのファイルの取得は続ける</li>
     *   <li>保存先への書き込みの失敗 ({@link FileStorageException}): どのファイルでも同じように失敗するため、そのまま投げる</li>
     * </ul>
     *
     * @param <T>    処理の結果の型
     * @param result 取得結果 (失敗した場合に書き込む)
     * @param target 標準エラー出力に表示する対象 (例: {@code 添付ファイル 資料.pdf (メッセージ 123)})
     * @param call   取得処理
     * @return 処理の結果。スキップ・失敗した場合は空
     * @throws FileStorageException 保存先への書き込みに失敗した場合
     */
    public static <T> Optional<T> attempt(JsonObject result, String target, Supplier<T> call) {
        try {
            return Optional.of(call.get());
        } catch (FileStorageException e) {
            throw e;
        } catch (ApiException e) {
            String detail = describe(e);
            Optional<SkipReason> reason = SkipReason.of(e.getResponseStatusCode());
            if (reason.isPresent()) {
                skip(result, target, reason.get(), detail);
            } else {
                fail(result, target, detail);
            }
            return Optional.empty();
        } catch (RuntimeException e) {
            // 通信エラーは SDK が RuntimeException (原因は IOException) に、
            // ダウンロード中の読み込みの失敗は UncheckedIOException (原因は IOException) にして投げる
            if (!(e.getCause() instanceof IOException cause)) {
                throw e;
            }
            fail(result, target, "通信エラー: " + cause);
            return Optional.empty();
        }
    }

    /**
     * 保存できたことを書き込む ({@code status} / {@code key} / {@code location})。
     *
     * @param result   取得結果
     * @param key      保存先の中での相対パス
     * @param location 保存した場所
     */
    public static void markSaved(JsonObject result, String key, String location) {
        result.addProperty("status", Status.SAVED.value());
        result.addProperty("key", key);
        result.addProperty("location", location);
    }

    /**
     * スキップしたことを書き込み ({@code status} / {@code reason})、標準エラー出力に表示する。
     *
     * @param result 取得結果
     * @param target 表示する対象
     * @param reason スキップした理由
     * @param detail 表示する詳細 (例: {@code HTTP 403 accessDenied})
     */
    public static void skip(JsonObject result, String target, SkipReason reason, String detail) {
        result.addProperty("status", Status.SKIPPED.value());
        result.addProperty("reason", reason.value());
        GraphJsonClient.warnSkipped(target, reason.value() + ": " + detail);
    }

    /** 失敗したことを書き込み ({@code status} / {@code error})、標準エラー出力に表示する。 */
    private static void fail(JsonObject result, String target, String error) {
        result.addProperty("status", Status.FAILED.value());
        result.addProperty("error", error);
        GraphJsonClient.warnFailed(target, error);
    }

    /** Graph API のエラーを表示用の文字列にする (ODataError ならエラーコードも付ける)。 */
    private static String describe(ApiException e) {
        if (e instanceof ODataError odataError) {
            return GraphJsonClient.describe(odataError);
        }
        return "HTTP " + e.getResponseStatusCode();
    }
}
