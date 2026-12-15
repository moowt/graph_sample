package com.example.graphsample.teams;

import com.example.graphsample.graph.GraphJsonClient;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.microsoft.graph.models.odataerrors.ODataError;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.kiota.RequestInformation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.example.graphsample.graph.GraphJsonClient.getRequest;
import static com.example.graphsample.graph.GraphJsonClient.preferUnknownEnumMembers;
import static com.example.graphsample.graph.GraphJsonClient.skipIfForbiddenOrNotFound;
import static com.example.graphsample.graph.GraphJsonClient.stringOrNull;
import static com.example.graphsample.graph.GraphJsonClient.values;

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
     * @param client Graph クライアント (アプリケーションアクセス。リクエストの組み立てに使う)
     * @param graph  リクエストを送り、応答 JSON を受け取るクライアント
     */
    public TeamsChannelService(GraphServiceClient client, GraphJsonClient graph) {
        this.client = client;
        this.graph = graph;
    }

    /**
     * 対象チームの全チャネルから、基準日時以降に作成された投稿・返信を取得する。
     *
     * <p>結果は、チーム → チャネル → メッセージの階層の JSON 配列。{@code messages} には、Graph API が返したメッセージを
     * 投稿・返信の区別なく 1 件ずつ入れる (投稿に含まれる {@code replies} は取り除く。返信は {@code replyToId} で投稿とつながる)。
     * 取得時点で削除済みのメッセージは含めない。チームにアクセスできない場合、そのチームは結果に含めない。
     *
     * <pre>
     * [{"teamId": "...",
     *   "channels": [{"channelId": "...", "displayName": "...", "membershipType": "...", "messages": [ ... ]}]}]
     * </pre>
     *
     * @param teamIds 対象チームの ID
     * @param since   基準日時 (この日時以降に作成されたメッセージを取得する)
     * @return チームごとの取得結果
     * @throws ODataError 権限不足 (403) と見つからない (404) 以外のエラーを Graph API が返した場合
     */
    public JsonArray fetchMessages(List<String> teamIds, Instant since) {
        JsonArray teamsOut = new JsonArray();
        for (String teamId : teamIds) {
            Optional<List<JsonObject>> channels = skipIfForbiddenOrNotFound("チーム " + teamId, () -> listChannels(teamId));
            if (channels.isEmpty()) {
                continue;
            }
            JsonArray channelsOut = new JsonArray();
            for (JsonObject channel : channels.get()) {
                String channelId = channel.get("id").getAsString();
                String displayName = stringOrNull(channel, "displayName");
                skipIfForbiddenOrNotFound("チャネル " + displayName + " (" + channelId + ")",
                        () -> fetchChannelMessages(teamId, channelId, since))
                        .ifPresent(messages -> {
                            JsonObject out = new JsonObject();
                            out.addProperty(TeamsJson.CHANNEL_ID, channelId);
                            out.addProperty(TeamsJson.DISPLAY_NAME, displayName);
                            out.addProperty(TeamsJson.MEMBERSHIP_TYPE, stringOrNull(channel, "membershipType"));
                            out.add(TeamsJson.MESSAGES, messages);
                            channelsOut.add(out);
                        });
            }
            JsonObject team = new JsonObject();
            team.addProperty(TeamsJson.TEAM_ID, teamId);
            team.add(TeamsJson.CHANNELS, channelsOut);
            teamsOut.add(team);
        }
        return teamsOut;
    }

    /** チームのチャネルの一覧を取得する (GET /teams/{team-id}/channels)。 */
    private List<JsonObject> listChannels(String teamId) {
        RequestInformation request = client.teams().byTeamId(teamId).channels().toGetRequestInformation(req -> {
            req.queryParameters.select = CHANNEL_SELECT;
            preferUnknownEnumMembers(req.headers);
        });
        return graph.listAll(request);
    }

    /**
     * チャネルの投稿の一覧を新しい順にたどり、基準日時以降に作成された投稿・返信を集める
     * (GET /teams/{team-id}/channels/{channel-id}/messages?$top=50&amp;$expand=replies)。
     */
    private JsonArray fetchChannelMessages(String teamId, String channelId, Instant since) {
        RequestInformation request = client.teams().byTeamId(teamId).channels().byChannelId(channelId).messages()
                .toGetRequestInformation(req -> {
                    req.queryParameters.top = PAGE_SIZE;
                    req.queryParameters.expand = new String[]{"replies"};
                    preferUnknownEnumMembers(req.headers);
                });
        JsonArray out = new JsonArray();
        graph.forEachPage(request, page -> {
            for (JsonElement element : values(page)) {
                JsonObject root = element.getAsJsonObject();
                List<JsonObject> replies = expandedReplies(root);
                // スレッドの並び順の基準 (投稿・返信の作成日時の最大値) が基準日時より前なら、以降のスレッドもすべて古い
                if (latestCreated(root, replies).isBefore(since)) {
                    return false;
                }
                String repliesNext = stringOrNull(root, "replies@odata.nextLink");
                if (repliesNext != null) {
                    replies.addAll(fetchRemainingReplies(repliesNext));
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
            return true;
        });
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
    private List<JsonObject> fetchRemainingReplies(String nextLink) {
        RequestInformation request = getRequest(nextLink);
        preferUnknownEnumMembers(request.headers);
        return graph.listAll(request);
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
}
