package com.example.graphsample;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.microsoft.graph.models.odataerrors.ODataError;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.graph.teams.item.channels.ChannelsRequestBuilder;
import com.microsoft.graph.teams.item.channels.item.messages.MessagesRequestBuilder;
import com.microsoft.graph.teams.item.channels.item.messages.item.replies.RepliesRequestBuilder;
import com.microsoft.kiota.RequestHeaders;
import com.microsoft.kiota.RequestInformation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Teams のチャネルメッセージ取得処理。
 *
 * <p>対象チームのチャネルごとに投稿の一覧を新しい順にたどり、基準日時以降に作成された投稿・返信を集める。
 * 投稿の一覧はスレッド (投稿 + 返信) の単位で、スレッド内で最後に投稿・返信が作成された日時の新しい順に返るため、
 * その日時が基準日時より前のスレッドが出たところで取得をやめる。
 * 作成後の編集・削除・リアクションの変化は拾わない (古いスレッドの変化は、並び順に反映されないため)。
 *
 * <p>メッセージは SDK のモデルに変換せず、Graph API が返した JSON のまま扱う。
 * 権限のないチャネル (アプリを追加していないプライベートチャネルなど) はスキップし、標準エラー出力に表示する。
 */
public final class TeamsChannelService {

    /** 投稿の一覧で 1 回に取得する件数 (API の上限)。 */
    private static final int PAGE_SIZE = 50;

    /** チャネルの一覧で取得するプロパティ (メールアドレスの取得は遅いため含めない)。 */
    private static final String[] CHANNEL_SELECT = {"id", "displayName", "membershipType"};

    private final GraphServiceClient client;
    private final GraphJsonClient graph;

    /**
     * TeamsChannelService を生成する。
     *
     * @param client Graph クライアント (アプリケーションアクセス)
     */
    public TeamsChannelService(GraphServiceClient client) {
        this.client = client;
        this.graph = new GraphJsonClient(client.getRequestAdapter());
    }

    /**
     * 対象チームの全チャネルから、基準日時以降に作成された投稿・返信を取得する。
     *
     * <p>結果は次の形の JSON。{@code messages} には、Graph API が返したメッセージを
     * 投稿・返信の区別なく 1 件ずつ入れる (投稿に含まれる {@code replies} は取り除く。返信は {@code replyToId} で投稿とつながる)。
     * 取得時点で削除済みのメッセージは含めない。
     *
     * <pre>
     * {"source": "teams-channel", "since": "...",
     *  "channels": [{"teamId": "...", "channelId": "...", "displayName": "...", "membershipType": "...",
     *                "messages": [ ... ]}]}
     * </pre>
     *
     * @param teamIds 対象チームの ID
     * @param since   基準日時 (この日時以降に作成されたメッセージを取得する)
     * @return 取得結果
     * @throws ODataError 権限不足 (403) と見つからない (404) 以外のエラーを Graph API が返した場合
     */
    public JsonObject fetchMessages(List<String> teamIds, Instant since) {
        JsonArray channelsOut = new JsonArray();
        for (String teamId : teamIds) {
            List<JsonObject> channels;
            try {
                channels = listChannels(teamId);
            } catch (ODataError e) {
                if (!isSkippable(e)) {
                    throw e;
                }
                warnSkipped("チーム " + teamId, e);
                continue;
            }
            for (JsonObject channel : channels) {
                String channelId = channel.get("id").getAsString();
                String displayName = stringOrNull(channel, "displayName");
                try {
                    JsonObject out = new JsonObject();
                    out.addProperty("teamId", teamId);
                    out.addProperty("channelId", channelId);
                    out.addProperty("displayName", displayName);
                    out.addProperty("membershipType", stringOrNull(channel, "membershipType"));
                    out.add("messages", fetchChannelMessages(teamId, channelId, since));
                    channelsOut.add(out);
                } catch (ODataError e) {
                    if (!isSkippable(e)) {
                        throw e;
                    }
                    warnSkipped("チャネル " + displayName + " (" + channelId + ")", e);
                }
            }
        }
        JsonObject result = new JsonObject();
        result.addProperty("source", AppConfig.Source.TEAMS_CHANNEL.key());
        result.addProperty("since", since.toString());
        result.add("channels", channelsOut);
        return result;
    }

    /** チームのチャネルの一覧を取得する (GET /teams/{team-id}/channels)。 */
    private List<JsonObject> listChannels(String teamId) {
        ChannelsRequestBuilder channels = client.teams().byTeamId(teamId).channels();
        RequestInformation request = channels.toGetRequestInformation(req -> {
            req.queryParameters.select = CHANNEL_SELECT;
            preferUnknownEnumMembers(req.headers);
        });
        List<JsonObject> result = new ArrayList<>();
        while (request != null) {
            JsonObject page = graph.sendForObject(request);
            page.getAsJsonArray("value").forEach(c -> result.add(c.getAsJsonObject()));
            String next = GraphJsonClient.nextLink(page);
            request = next == null ? null
                    : channels.withUrl(next).toGetRequestInformation(req -> preferUnknownEnumMembers(req.headers));
        }
        return result;
    }

    /**
     * チャネルの投稿の一覧を新しい順にたどり、基準日時以降に作成された投稿・返信を集める
     * (GET /teams/{team-id}/channels/{channel-id}/messages?$top=50&amp;$expand=replies)。
     */
    private JsonArray fetchChannelMessages(String teamId, String channelId, Instant since) {
        MessagesRequestBuilder messages = client.teams().byTeamId(teamId).channels().byChannelId(channelId).messages();
        RequestInformation request = messages.toGetRequestInformation(req -> {
            req.queryParameters.top = PAGE_SIZE;
            req.queryParameters.expand = new String[]{"replies"};
            preferUnknownEnumMembers(req.headers);
        });
        JsonArray out = new JsonArray();
        while (request != null) {
            JsonObject page = graph.sendForObject(request);
            for (JsonElement element : page.getAsJsonArray("value")) {
                JsonObject root = element.getAsJsonObject();
                List<JsonObject> replies = expandedReplies(root);
                // スレッドの並び順の基準 (投稿・返信の作成日時の最大値) が基準日時より前なら、以降のスレッドもすべて古い
                if (latestCreated(root, replies).isBefore(since)) {
                    return out;
                }
                String repliesNext = stringOrNull(root, "replies@odata.nextLink");
                if (repliesNext != null) {
                    replies.addAll(fetchRemainingReplies(messages, root.get("id").getAsString(), repliesNext));
                }
                if (isTarget(root, since)) {
                    out.add(withoutReplies(root));
                }
                for (JsonObject reply : replies) {
                    if (isTarget(reply, since)) {
                        out.add(reply);
                    }
                }
            }
            String next = GraphJsonClient.nextLink(page);
            request = next == null ? null
                    : messages.withUrl(next).toGetRequestInformation(req -> preferUnknownEnumMembers(req.headers));
        }
        return out;
    }

    /** $expand=replies で投稿と一緒に返った返信 (最大 200 件)。 */
    private static List<JsonObject> expandedReplies(JsonObject root) {
        List<JsonObject> replies = new ArrayList<>();
        JsonArray array = root.getAsJsonArray("replies");
        if (array != null) {
            array.forEach(r -> replies.add(r.getAsJsonObject()));
        }
        return replies;
    }

    /** 返信が 200 件を超える投稿について、残りの返信を replies@odata.nextLink からたどる。 */
    private List<JsonObject> fetchRemainingReplies(MessagesRequestBuilder messages, String rootId, String nextLink) {
        RepliesRequestBuilder replies = messages.byChatMessageId(rootId).replies();
        List<JsonObject> result = new ArrayList<>();
        String next = nextLink;
        while (next != null) {
            JsonObject page = graph.sendForObject(
                    replies.withUrl(next).toGetRequestInformation(req -> preferUnknownEnumMembers(req.headers)));
            page.getAsJsonArray("value").forEach(r -> result.add(r.getAsJsonObject()));
            next = GraphJsonClient.nextLink(page);
        }
        return result;
    }

    /** スレッド内で最後に投稿・返信が作成された日時。 */
    private static Instant latestCreated(JsonObject root, List<JsonObject> replies) {
        Instant latest = createdDateTime(root);
        for (JsonObject reply : replies) {
            Instant created = createdDateTime(reply);
            if (created.isAfter(latest)) {
                latest = created;
            }
        }
        return latest;
    }

    /** 基準日時以降に作成され、取得時点で削除されていないメッセージなら true。 */
    private static boolean isTarget(JsonObject message, Instant since) {
        return !createdDateTime(message).isBefore(since) && stringOrNull(message, "deletedDateTime") == null;
    }

    /** 投稿から replies 関連のプロパティを取り除いたコピー。 */
    private static JsonObject withoutReplies(JsonObject root) {
        JsonObject copy = root.deepCopy();
        copy.remove("replies");
        copy.remove("replies@odata.context");
        copy.remove("replies@odata.nextLink");
        return copy;
    }

    private static Instant createdDateTime(JsonObject message) {
        return Instant.parse(message.get("createdDateTime").getAsString());
    }

    private static String stringOrNull(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    private static void preferUnknownEnumMembers(RequestHeaders headers) {
        headers.add("Prefer", GraphJsonClient.PREFER_INCLUDE_UNKNOWN_ENUM_MEMBERS);
    }

    /** 権限がない (403) または見つからない (404) 場合はスキップして処理を続ける。 */
    private static boolean isSkippable(ODataError e) {
        return e.getResponseStatusCode() == 403 || e.getResponseStatusCode() == 404;
    }

    private static void warnSkipped(String target, ODataError e) {
        String code = e.getError() != null ? e.getError().getCode() : null;
        System.err.println("スキップ: " + target + " (HTTP " + e.getResponseStatusCode()
                + (code != null ? " " + code : "") + ")");
    }
}
