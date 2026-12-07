package com.example.graphsample;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.microsoft.graph.chats.item.messages.MessagesRequestBuilder;
import com.microsoft.graph.models.odataerrors.ODataError;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.graph.users.item.chats.ChatsRequestBuilder;
import com.microsoft.kiota.RequestInformation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static com.example.graphsample.GraphJsonClient.describe;
import static com.example.graphsample.GraphJsonClient.isForbiddenOrNotFound;
import static com.example.graphsample.GraphJsonClient.preferUnknownEnumMembers;
import static com.example.graphsample.GraphJsonClient.stringOrNull;

/**
 * Teams のチャットメッセージ取得処理。
 *
 * <p>対象ユーザーごとにチャットの一覧を取得し、チャット ID で重複を除いてから、
 * チャットごとに基準日時以降に更新 (作成・編集・削除・リアクション) されたメッセージを取得する。
 * チャットのメッセージは最終更新日時で絞り込めるため、チャネルと異なり、既存のメッセージの変化も取得できる。
 *
 * <p>メッセージは SDK のモデルに変換せず、Graph API が返した JSON のまま扱う。
 * 他テナントのチャットは除外し、メッセージを読む権限のないチャット (アプリ (RSC) を追加していないチャットなど) は
 * スキップして標準エラー出力に表示する。
 */
public final class TeamsChatService {

    /** チャットの一覧・メッセージで 1 回に取得する件数 (API の上限)。 */
    private static final int PAGE_SIZE = 50;

    /** テナント ID (GUID) の形式。tenant.id にドメイン名が指定された場合は、他テナントの判定を行わない。 */
    private static final Pattern GUID = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final GraphServiceClient client;
    private final GraphJsonClient graph;
    private final String tenantId;

    /**
     * TeamsChatService を生成する。
     *
     * @param client   Graph クライアント (アプリケーションアクセス)
     * @param tenantId 自テナントの ID (他テナントのチャットの除外に使う。GUID でない場合は除外しない)
     */
    public TeamsChatService(GraphServiceClient client, String tenantId) {
        this.client = client;
        this.graph = new GraphJsonClient(client.getRequestAdapter());
        this.tenantId = GUID.matcher(tenantId).matches() ? tenantId : null;
    }

    /**
     * 対象ユーザーが参加しているチャットから、基準日時以降に更新されたメッセージを取得する。
     *
     * <p>結果は次の形の JSON。{@code messages} には、Graph API が返したメッセージをそのまま入れる。
     * 新しく作成されたメッセージに加えて、基準日時より前に作成され、基準日時以降に編集・削除・リアクションがあった
     * メッセージも含む ({@code createdDateTime} と基準日時の比較、{@code deletedDateTime} の有無で区別できる)。
     *
     * <pre>
     * {"source": "teams-chat", "since": "...",
     *  "chats": [{"chatId": "...", "chatType": "...", "topic": "...", "messages": [ ... ]}]}
     * </pre>
     *
     * @param userIds 対象ユーザーのユーザー ID または UPN
     * @param since   基準日時 (この日時より後に更新されたメッセージを取得する)
     * @return 取得結果
     * @throws ODataError 権限不足 (403) と見つからない (404) 以外のエラーを Graph API が返した場合
     */
    public JsonObject fetchMessages(List<String> userIds, Instant since) {
        Map<String, JsonObject> chats = new LinkedHashMap<>();
        for (String userId : userIds) {
            try {
                for (JsonObject chat : listChats(userId)) {
                    chats.putIfAbsent(chat.get("id").getAsString(), chat);
                }
            } catch (ODataError e) {
                if (!isForbiddenOrNotFound(e)) {
                    throw e;
                }
                warnSkipped("ユーザー " + userId, describe(e));
            }
        }

        JsonArray chatsOut = new JsonArray();
        for (JsonObject chat : chats.values()) {
            String chatId = chat.get("id").getAsString();
            String chatTenantId = stringOrNull(chat, "tenantId");
            if (tenantId != null && chatTenantId != null && !tenantId.equalsIgnoreCase(chatTenantId)) {
                warnSkipped("チャット " + chatId, "他テナントのチャット");
                continue;
            }
            try {
                JsonObject out = new JsonObject();
                out.addProperty("chatId", chatId);
                out.addProperty("chatType", stringOrNull(chat, "chatType"));
                out.addProperty("topic", stringOrNull(chat, "topic"));
                out.add("messages", fetchChatMessages(chatId, since));
                chatsOut.add(out);
            } catch (ODataError e) {
                if (!isForbiddenOrNotFound(e)) {
                    throw e;
                }
                warnSkipped("チャット " + chatId, describe(e));
            }
        }
        JsonObject result = new JsonObject();
        result.addProperty("source", AppConfig.Source.TEAMS_CHAT.key());
        result.addProperty("since", since.toString());
        result.add("chats", chatsOut);
        return result;
    }

    /** ユーザーが参加しているチャットの一覧を取得する (GET /users/{user-id}/chats)。 */
    private List<JsonObject> listChats(String userId) {
        ChatsRequestBuilder chats = client.users().byUserId(userId).chats();
        RequestInformation request = chats.toGetRequestInformation(req -> {
            req.queryParameters.top = PAGE_SIZE;
            preferUnknownEnumMembers(req.headers);
        });
        List<JsonObject> result = new ArrayList<>();
        while (request != null) {
            JsonObject page = graph.sendForObject(request);
            page.getAsJsonArray("value").forEach(c -> result.add(c.getAsJsonObject()));
            String next = GraphJsonClient.nextLink(page);
            request = next == null ? null
                    : chats.withUrl(next).toGetRequestInformation(req -> preferUnknownEnumMembers(req.headers));
        }
        return result;
    }

    /**
     * チャットのメッセージのうち、基準日時より後に更新されたものを取得する
     * (GET /chats/{chat-id}/messages?$orderby=lastModifiedDateTime desc&amp;$filter=lastModifiedDateTime gt {基準日時})。
     * $filter と $orderby には同じプロパティを指定する (異なると $filter が無視される)。
     */
    private JsonArray fetchChatMessages(String chatId, Instant since) {
        MessagesRequestBuilder messages = client.chats().byChatId(chatId).messages();
        RequestInformation request = messages.toGetRequestInformation(req -> {
            req.queryParameters.top = PAGE_SIZE;
            req.queryParameters.orderby = new String[]{"lastModifiedDateTime desc"};
            req.queryParameters.filter = "lastModifiedDateTime gt " + since;
            preferUnknownEnumMembers(req.headers);
        });
        JsonArray out = new JsonArray();
        while (request != null) {
            JsonObject page = graph.sendForObject(request);
            page.getAsJsonArray("value").forEach(out::add);
            String next = GraphJsonClient.nextLink(page);
            request = next == null ? null
                    : messages.withUrl(next).toGetRequestInformation(req -> preferUnknownEnumMembers(req.headers));
        }
        return out;
    }

    /** スキップした対象と理由を標準エラー出力に表示する。 */
    private static void warnSkipped(String target, String reason) {
        System.err.println("スキップ: " + target + " (" + reason + ")");
    }
}
