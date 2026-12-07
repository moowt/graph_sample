package com.example.graphsample;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.microsoft.graph.models.odataerrors.ODataError;
import com.microsoft.kiota.RequestHeaders;

/**
 * Teams のチャネル・チャットの取得処理で共通に使う小さな処理。
 */
final class TeamsSupport {

    private TeamsSupport() {
    }

    /** JSON オブジェクトの文字列プロパティ。無いか null なら null。 */
    static String stringOrNull(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    /** 列挙型の新しい値 (システムメッセージ・共有チャネルなど) を受け取るための Prefer ヘッダーを付ける。 */
    static void preferUnknownEnumMembers(RequestHeaders headers) {
        headers.add("Prefer", GraphJsonClient.PREFER_INCLUDE_UNKNOWN_ENUM_MEMBERS);
    }

    /** 権限がない (403) または見つからない (404) なら true。スキップして処理を続ける対象。 */
    static boolean isSkippable(ODataError e) {
        return e.getResponseStatusCode() == 403 || e.getResponseStatusCode() == 404;
    }

    /** スキップした対象を標準エラー出力に表示する。 */
    static void warnSkipped(String target, ODataError e) {
        String code = e.getError() != null ? e.getError().getCode() : null;
        warnSkipped(target, "HTTP " + e.getResponseStatusCode() + (code != null ? " " + code : ""));
    }

    /** スキップした対象と理由を標準エラー出力に表示する。 */
    static void warnSkipped(String target, String reason) {
        System.err.println("スキップ: " + target + " (" + reason + ")");
    }
}
