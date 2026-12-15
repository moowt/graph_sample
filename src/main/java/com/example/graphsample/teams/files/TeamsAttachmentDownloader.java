package com.example.graphsample.teams.files;

import com.example.graphsample.graph.GraphJsonClient;
import com.example.graphsample.storage.FileStorage;
import com.example.graphsample.storage.StorageKeys;
import com.example.graphsample.teams.files.FileDownloadResult.SkipReason;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.example.graphsample.graph.GraphJsonClient.stringOrNull;

/**
 * Teams のメッセージの添付ファイル (SharePoint / OneDrive にあるファイル) を取得し、{@link FileStorage} に保存する。
 *
 * <p>{@code attachments} のうち {@code contentType} が {@code reference} (ファイルへのリンク) のものについて、
 * 次の順に処理する。保存先が SharePoint でも OneDrive でも同じ手順になる。
 * <ol>
 *   <li>{@code contentUrl} を共有 ID ({@code u!} + URL を Base64URL でエンコードしたもの) に変換する</li>
 *   <li>ドライブのアイテムを取得する (GET /shares/{共有 ID}/driveItem)。ファイル以外 (フォルダーなど) へのリンクはスキップする</li>
 *   <li>取得済みのファイル (driveId + itemId) は、ダウンロードせずに前回の保存結果を使う</li>
 *   <li>100 MB を超えるファイルはダウンロードしない</li>
 *   <li>本体をストリームでダウンロードし (GET /drives/{driveId}/items/{itemId}/content)、保存する</li>
 * </ol>
 *
 * <p>取得には、ファイルを読む権限 ({@code Files.Read.All} など) が必要。
 * 取得できないファイル (権限がない・見つからない・SharePoint / OneDrive 以外やファイル以外へのリンク) はスキップ
 * (共有 ID で解決できない場合、Graph は権限がないときも、ファイルが無いときも 403 を返すため、両者は区別できない)、
 * 一時的なエラーで取得できないファイルは失敗として、結果に記録して標準エラー出力にも表示し、ほかのファイルの取得を続ける
 * (扱いは {@link FileDownloadResult#attempt})。
 * 同じファイルが複数のメッセージから参照されることがあるため、1 つのインスタンスで取得したファイルは再取得しない。
 */
public final class TeamsAttachmentDownloader {

    /** ダウンロードするファイルの上限 (100 MB)。これを超えるファイルはスキップする。 */
    public static final long MAX_SIZE = 100L * 1024 * 1024;

    /** SharePoint / OneDrive のホスト ({テナント名}.sharepoint.com・{テナント名}-my.sharepoint.com、中国版の .sharepoint.cn など)。 */
    private static final Pattern SHAREPOINT_HOST = Pattern.compile("(?i)^[a-z0-9-]+\\.sharepoint(-mil)?\\.(com|cn|us|de)$");

    /** URL のホスト部分。 */
    private static final Pattern URL_HOST = Pattern.compile("(?i)^https://([^/:?#]+)");

    /** ドライブのアイテムで取得するプロパティ (file はファイルの場合だけ返る)。 */
    private static final String[] DRIVE_ITEM_SELECT = {"id", "name", "size", "parentReference", "file"};

    private final GraphServiceClient client;
    private final GraphJsonClient graph;
    private final FileStorage storage;
    /** 取得済みのファイル ({driveId}/{itemId} → 保存先)。 */
    private final Map<String, SavedFile> savedFiles = new HashMap<>();

    /** 保存したファイルの保存先。 */
    private record SavedFile(String key, String location) {
    }

    /**
     * TeamsAttachmentDownloader を生成する。
     *
     * @param client  Graph クライアント (リクエストの組み立てに使う)
     * @param graph   リクエストを送り、応答を受け取るクライアント
     * @param storage ファイルの保存先
     */
    public TeamsAttachmentDownloader(GraphServiceClient client, GraphJsonClient graph, FileStorage storage) {
        this.client = client;
        this.graph = graph;
        this.storage = storage;
    }

    /**
     * メッセージの添付ファイルを取得し、保存先に保存する。
     *
     * <p>キーは {@code attachments/{driveId}/{itemId}/{ファイル名}} (ファイルごと。同じファイルは 1 回だけ保存する)。
     * 結果は添付ファイルごとの一覧で、各要素は次の形。
     *
     * <pre>
     * {"messageId": "...", "attachmentId": "...", "name": "(添付の名前)", "contentUrl": "(元の URL)",
     *  "status": "saved" | "skipped" | "failed",
     *  "driveId": "...", "itemId": "...", "size": 123,              (ドライブのアイテムを取得できた場合)
     *  "key": "...", "location": "...",                             (saved の場合)
     *  "reason": "too-large" | "inaccessible" | "not-found" | "unsupported",   (skipped の場合)
     *  "error": "(失敗の内容)"}                                     (failed の場合)
     * </pre>
     *
     * <p>理由 ({@link FileDownloadResult.SkipReason}): too-large は 100 MB 超、inaccessible は 403 (権限がない、またはファイルが無い)、
     * not-found は 404、unsupported は SharePoint / OneDrive 以外へのリンク・ファイル以外 (フォルダーなど) へのリンク・400 など。
     *
     * @param messages Graph API が返したメッセージの配列
     * @return 添付ファイルごとの結果
     * @throws com.example.graphsample.storage.FileStorageException 保存先への書き込みに失敗した場合
     */
    public JsonArray download(JsonArray messages) {
        JsonArray results = new JsonArray();
        for (JsonElement element : messages) {
            JsonObject message = element.getAsJsonObject();
            JsonElement attachments = message.get("attachments");
            if (attachments == null || !attachments.isJsonArray()) {
                continue;
            }
            String messageId = message.get("id").getAsString();
            for (JsonElement a : attachments.getAsJsonArray()) {
                JsonObject attachment = a.getAsJsonObject();
                String contentUrl = stringOrNull(attachment, "contentUrl");
                if (!"reference".equals(stringOrNull(attachment, "contentType")) || contentUrl == null) {
                    continue; // 転送されたメッセージ・カードなどは対象外
                }
                JsonObject result = new JsonObject();
                result.addProperty("messageId", messageId);
                result.addProperty("attachmentId", stringOrNull(attachment, "id"));
                result.addProperty("name", stringOrNull(attachment, "name"));
                result.addProperty("contentUrl", contentUrl);
                String target = "添付ファイル " + stringOrNull(attachment, "name") + " (メッセージ " + messageId + ")";
                downloadAttachment(contentUrl, result, target);
                results.add(result);
            }
        }
        return results;
    }

    /** 1 つの添付ファイルを取得・保存し、結果を {@code result} に書き込む。 */
    private void downloadAttachment(String contentUrl, JsonObject result, String target) {
        if (!isSharePointUrl(contentUrl)) {
            FileDownloadResult.skip(result, target, SkipReason.UNSUPPORTED, "SharePoint / OneDrive 以外へのリンク");
            return;
        }
        Optional<JsonObject> found = FileDownloadResult.attempt(result, target,
                () -> graph.sendForObject(client.shares().bySharedDriveItemId(shareId(contentUrl)).driveItem()
                        .toGetRequestInformation(req -> req.queryParameters.select = DRIVE_ITEM_SELECT)));
        if (found.isEmpty()) {
            return;
        }
        JsonObject item = found.get();
        if (!item.has("file")) {
            FileDownloadResult.skip(result, target, SkipReason.UNSUPPORTED, "ファイル以外 (フォルダーなど) へのリンク");
            return;
        }
        String driveId = driveIdOf(item);
        String itemId = stringOrNull(item, "id");
        JsonElement sizeValue = item.get("size");
        if (driveId == null || itemId == null || sizeValue == null || sizeValue.isJsonNull()) {
            FileDownloadResult.skip(result, target, SkipReason.UNSUPPORTED, "ドライブのアイテムに driveId・id・size が無い");
            return;
        }
        long size = sizeValue.getAsLong();
        result.addProperty("driveId", driveId);
        result.addProperty("itemId", itemId);
        result.addProperty("size", size);

        String fileId = StorageKeys.join(driveId, itemId);
        SavedFile saved = savedFiles.get(fileId);
        if (saved != null) {
            FileDownloadResult.markSaved(result, saved.key(), saved.location());
            return;
        }
        if (size > MAX_SIZE) {
            FileDownloadResult.skip(result, target, SkipReason.TOO_LARGE, size + " バイト");
            return;
        }
        String key = StorageKeys.join("attachments", StorageKeys.safeName(driveId), StorageKeys.safeName(itemId),
                StorageKeys.safeFileName(stringOrNull(item, "name")));
        FileDownloadResult.attempt(result, target,
                        () -> graph.download(client.drives().byDriveId(driveId).items().byDriveItemId(itemId).content()
                                .toGetRequestInformation(), body -> storage.save(key, body)))
                .ifPresent(location -> {
                    FileDownloadResult.markSaved(result, key, location);
                    savedFiles.put(fileId, new SavedFile(key, location));
                });
    }

    /** ドライブのアイテムの parentReference.driveId。無ければ null。 */
    private static String driveIdOf(JsonObject item) {
        JsonElement parent = item.get("parentReference");
        if (parent == null || !parent.isJsonObject()) {
            return null;
        }
        return stringOrNull(parent.getAsJsonObject(), "driveId");
    }

    /**
     * 共有 URL を共有 ID に変換する ({@code u!} + URL を Base64URL でエンコードし、末尾の {@code =} を除いたもの)。
     *
     * @param url 共有 URL (添付ファイルの contentUrl)
     * @return 共有 ID
     */
    public static String shareId(String url) {
        return "u!" + Base64.getUrlEncoder().withoutPadding().encodeToString(url.getBytes(StandardCharsets.UTF_8));
    }

    /** SharePoint / OneDrive の URL かどうか (ホスト名で判定する)。 */
    private static boolean isSharePointUrl(String url) {
        // contentUrl のパスには空白や日本語がそのまま入ることがあるため、URI として解析せずにホスト部分だけを取り出す
        Matcher m = URL_HOST.matcher(url);
        return m.find() && SHAREPOINT_HOST.matcher(m.group(1)).matches();
    }
}
