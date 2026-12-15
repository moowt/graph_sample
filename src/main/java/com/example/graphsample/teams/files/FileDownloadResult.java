package com.example.graphsample.teams.files;

import com.google.gson.JsonObject;
import com.microsoft.graph.models.odataerrors.ODataError;

/**
 * 本文の画像・添付ファイルの取得結果 (出力 JSON の {@code images} / {@code attachments} の各要素) に、
 * 保存できたか ({@code status}) と、保存先 ({@code key} / {@code location}) またはスキップした理由 ({@code reason}) を書き込む。
 * {@link TeamsImageDownloader} と {@link TeamsAttachmentDownloader} で、値と項目名を揃えるためにまとめている。
 *
 * <pre>
 * "status": "saved",   "key": "(保存先の中での相対パス)", "location": "(保存した場所)"
 * "status": "skipped", "reason": "too-large" | "inaccessible" | "not-found" | "unsupported"
 * </pre>
 */
public final class FileDownloadResult {

    private FileDownloadResult() {
    }

    /** 取得結果 ({@code status} の値)。 */
    public enum Status {
        /** 保存した (同じファイルを保存済みで、その結果を使った場合も含む)。 */
        SAVED("saved"),
        /** スキップした (理由は {@link SkipReason})。 */
        SKIPPED("skipped");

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
        /** 400、または SharePoint / OneDrive 以外へのリンクなど、Graph API で扱えないもの。 */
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
         * Graph API のエラーから理由を決める。403 は {@link #INACCESSIBLE}、404 は {@link #NOT_FOUND}、400 は {@link #UNSUPPORTED}。
         *
         * @param e Graph API のエラー
         * @return スキップした理由
         * @throws ODataError 403 / 404 / 400 以外のエラーの場合 ({@code e} をそのまま送出する)
         */
        public static SkipReason of(ODataError e) {
            return switch (e.getResponseStatusCode()) {
                case 403 -> INACCESSIBLE;
                case 404 -> NOT_FOUND;
                case 400 -> UNSUPPORTED;
                default -> throw e;
            };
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
     * スキップしたことを書き込む ({@code status} / {@code reason})。
     *
     * @param result 取得結果
     * @param reason スキップした理由
     */
    public static void markSkipped(JsonObject result, SkipReason reason) {
        result.addProperty("status", Status.SKIPPED.value());
        result.addProperty("reason", reason.value());
    }
}
