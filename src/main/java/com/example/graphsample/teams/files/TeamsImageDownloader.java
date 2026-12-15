package com.example.graphsample.teams.files;

import com.example.graphsample.graph.GraphJsonClient;
import com.example.graphsample.storage.FileStorage;
import com.example.graphsample.storage.StorageKeys;
import com.example.graphsample.teams.files.FileDownloadResult.SkipReason;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.microsoft.graph.models.odataerrors.ODataError;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.example.graphsample.graph.GraphJsonClient.describe;
import static com.example.graphsample.graph.GraphJsonClient.isForbiddenOrNotFound;
import static com.example.graphsample.graph.GraphJsonClient.stringOrNull;
import static com.example.graphsample.graph.GraphJsonClient.warnSkipped;

/**
 * Teams のメッセージの本文に貼った画像 (hostedContents) を取得し、{@link FileStorage} に保存する。
 *
 * <p>本文の HTML にある {@code <img src=".../hostedContents/{id}/$value">} の URL を Graph API で呼ぶ。
 * 画像はメッセージと一体で保存されているため、メッセージを読む権限で取得できる
 * (チャットの画像を RSC の権限で取得できるかは未確認)。
 * ファイルとして添付したもの ({@code attachments}。SharePoint / OneDrive にある) は対象外。
 *
 * <p>取得できない画像 (権限がない・見つからない) はスキップし、結果に理由を記録して、標準エラー出力にも表示する。
 */
public final class TeamsImageDownloader {

    private static final Pattern IMG_TAG = Pattern.compile("<img\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern SRC = Pattern.compile("\\bsrc=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern ALT = Pattern.compile("\\balt=\"([^\"]*)\"", Pattern.CASE_INSENSITIVE);
    /** 元のファイル名 (alt) から拡張子として使う部分。 */
    private static final Pattern EXTENSION = Pattern.compile("\\.([A-Za-z0-9]{1,5})$");

    private final GraphJsonClient graph;
    private final FileStorage storage;

    /**
     * TeamsImageDownloader を生成する。
     *
     * @param graph   リクエストを送り、応答を受け取るクライアント
     * @param storage 画像の保存先
     */
    public TeamsImageDownloader(GraphJsonClient graph, FileStorage storage) {
        this.graph = graph;
        this.storage = storage;
    }

    /**
     * メッセージの本文に貼った画像を取得し、保存先に保存する。
     *
     * <p>キーは {@code {keyPrefix}/{メッセージ ID}-{メッセージ内の連番}{拡張子}} (拡張子は本文の {@code alt} の元のファイル名から付ける)。
     * 結果は画像ごとの一覧で、各要素は次の形。
     *
     * <pre>
     * {"messageId": "...", "src": "(Graph の URL)", "alt": "(元のファイル名)",
     *  "status": "saved" | "skipped",
     *  "key": "(保存先の中での相対パス)", "location": "(保存した場所)",   (saved の場合)
     *  "reason": "inaccessible" | "not-found"}                            (skipped の場合)
     * </pre>
     *
     * <p>理由 ({@link FileDownloadResult.SkipReason}): inaccessible は 403 (権限がない)、not-found は 404 (見つからない)。
     *
     * @param messages  Graph API が返したメッセージの配列
     * @param keyPrefix キーの先頭部分 (例: {@code channels/{チーム ID}/{チャネル ID}})
     * @return 画像ごとの結果
     * @throws ODataError 権限不足 (403) と見つからない (404) 以外のエラーを Graph API が返した場合
     * @throws java.io.UncheckedIOException 保存に失敗した場合
     */
    public JsonArray download(JsonArray messages, String keyPrefix) {
        JsonArray results = new JsonArray();
        for (JsonElement element : messages) {
            JsonObject message = element.getAsJsonObject();
            String messageId = message.get("id").getAsString();
            JsonElement body = message.get("body");
            String content = body != null && body.isJsonObject() ? stringOrNull(body.getAsJsonObject(), "content") : null;
            if (content == null) {
                continue;
            }
            int index = 0;
            Matcher tag = IMG_TAG.matcher(content);
            while (tag.find()) {
                String src = attribute(SRC, tag.group());
                if (src == null || !src.contains("/hostedContents/")) {
                    continue;
                }
                index++;
                String alt = attribute(ALT, tag.group());
                JsonObject result = new JsonObject();
                result.addProperty("messageId", messageId);
                result.addProperty("src", src);
                result.addProperty("alt", alt);
                String key = StorageKeys.join(keyPrefix, StorageKeys.safeName(messageId) + "-" + index + extension(alt));
                try {
                    String location = graph.download(GraphJsonClient.getRequest(src), data -> storage.save(key, data));
                    FileDownloadResult.markSaved(result, key, location);
                } catch (ODataError e) {
                    if (!isForbiddenOrNotFound(e)) {
                        throw e;
                    }
                    SkipReason reason = SkipReason.of(e);
                    FileDownloadResult.markSkipped(result, reason);
                    warnSkipped("メッセージ " + messageId + " の画像", reason.value() + ": " + describe(e));
                }
                results.add(result);
            }
        }
        return results;
    }

    /** img タグから属性の値を取り出す (HTML の &amp;amp; は & に戻す)。無ければ null。 */
    private static String attribute(Pattern pattern, String tag) {
        Matcher m = pattern.matcher(tag);
        return m.find() ? m.group(1).replace("&amp;", "&") : null;
    }

    /** 元のファイル名から拡張子 (.jpeg など) を取り出す。取り出せなければ空文字。 */
    private static String extension(String alt) {
        if (alt == null) {
            return "";
        }
        Matcher m = EXTENSION.matcher(alt);
        return m.find() ? "." + m.group(1).toLowerCase() : "";
    }
}
