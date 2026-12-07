package com.example.graphsample;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.microsoft.graph.models.odataerrors.ODataError;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import java.nio.file.Path;

/**
 * Microsoft Graph でメールと Teams のメッセージを取得するサンプル。
 * Graph API の応答 JSON を整形して標準出力に出す (補足情報は標準エラー出力)。
 *
 * <p>取得対象は設定ファイルの source、取得内容 (検索条件・基準日時など) は取得対象ごとの mail.* / teams.* で指定する。
 * 引数は設定ファイルのパスのみ。
 *
 * <pre>
 * 使い方:
 *   (引数なし)            ./config.properties を使う
 *   --config PATH        設定ファイルを指定する
 * </pre>
 */
public final class App {

    /** 出力用。Graph の応答をそのまま出すため、値が null の項目も省略しない。 */
    private static final Gson PRETTY = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create();

    private App() {
    }

    /**
     * エントリーポイント。結果の JSON を標準出力に出し、エラー時は終了コード 1 で終了する。
     *
     * @param args コマンドライン引数 ({@code --config PATH} のみ)
     */
    public static void main(String[] args) {
        try {
            AppConfig config = AppConfig.load(parseConfigPath(args));

            GraphServiceClient client = GraphClientFactory.create(config);
            GraphJsonClient graph = new GraphJsonClient(client.getRequestAdapter());
            JsonElement result = switch (config.source()) {
                case MAIL -> fetchMail(client, graph, config.authMode(), config.mail());
                case TEAMS -> fetchTeams(client, graph, config.teams(), config.credentials().tenantId());
            };
            System.out.println(PRETTY.toJson(result));
        } catch (ODataError e) {
            // Graph API がエラーを返した場合 (権限不足、存在しない ID など)
            System.err.println("Graph API エラー: HTTP " + e.getResponseStatusCode());
            if (e.getError() != null) {
                System.err.println("  code   : " + e.getError().getCode());
                System.err.println("  message: " + e.getError().getMessage());
            }
            System.exit(1);
        } catch (IllegalArgumentException | IllegalStateException e) {
            System.err.println("エラー: " + e.getMessage());
            System.exit(1);
        } catch (Exception e) {
            // 認証失敗などはここに来る。原因 (AADSTS エラーコード等) まで表示する
            System.err.println("エラー: " + e);
            for (Throwable c = e.getCause(); c != null; c = c.getCause()) {
                System.err.println("  原因: " + c);
            }
            System.exit(1);
        }
    }

    /** メールの一覧または個別取得の応答 JSON を返す。 */
    private static JsonElement fetchMail(GraphServiceClient client, GraphJsonClient graph,
                                         AppConfig.AuthMode authMode, AppConfig.MailSettings settings) {
        MailService mail = MailService.create(client, graph, authMode, settings.user());
        System.err.println("メールボックス: " + mail.describeMailbox());
        String json;
        if (settings.messageId() != null) {
            System.err.println("個別取得: " + settings.messageId());
            json = mail.getMessageJson(settings.messageId());
        } else {
            System.err.println("検索条件: " + settings.searchCriteria());
            json = mail.listMessagesJson(settings.searchCriteria());
        }
        return JsonParser.parseString(json);
    }

    /**
     * Teams のチャネルメッセージ・チャットメッセージのうち、対象を指定したものを取得し、1 つの JSON にまとめて返す。
     * 指定しなかった方のキー (teams / chats) は出力しない。
     */
    private static JsonElement fetchTeams(GraphServiceClient client, GraphJsonClient graph,
                                          AppConfig.TeamsSettings settings, String tenantId) {
        System.err.println("基準日時: " + settings.since()
                + " (チャネル: この日時以降に作成されたメッセージ / チャット: この日時より後に更新されたメッセージ)");
        JsonObject result = new JsonObject();
        result.addProperty("source", AppConfig.Source.TEAMS.key());
        result.addProperty("since", settings.since().toString());
        if (settings.fetchesChannels()) {
            System.err.println("チャネルの対象チーム: " + String.join(", ", settings.channelTeamIds()));
            result.add("teams", new TeamsChannelService(client, graph)
                    .fetchMessages(settings.channelTeamIds(), settings.since()));
        }
        if (settings.fetchesChats()) {
            System.err.println("チャットの対象ユーザー: " + String.join(", ", settings.chatUsers()));
            result.add("chats", new TeamsChatService(client, graph, tenantId)
                    .fetchMessages(settings.chatUsers(), settings.since()));
        }
        if (settings.downloadDir() != null) {
            System.err.println("本文の画像の保存先: " + settings.downloadDir());
            downloadImages(result, new TeamsImageDownloader(graph), settings.downloadDir());
        }
        return result;
    }

    /**
     * 取得したメッセージの本文に貼った画像を保存し、チャネル・チャットごとに保存した画像の一覧 (images) を追加する。
     * 保存先は {保存先}/channels/{チーム ID}/{チャネル ID}/ と {保存先}/chats/{チャット ID}/。
     */
    private static void downloadImages(JsonObject result, TeamsImageDownloader downloader, Path baseDir) {
        if (result.has("teams")) {
            for (JsonElement team : result.getAsJsonArray("teams")) {
                String teamId = team.getAsJsonObject().get("teamId").getAsString();
                for (JsonElement element : team.getAsJsonObject().getAsJsonArray("channels")) {
                    JsonObject channel = element.getAsJsonObject();
                    Path dir = baseDir.resolve("channels")
                            .resolve(TeamsImageDownloader.safeName(teamId))
                            .resolve(TeamsImageDownloader.safeName(channel.get("channelId").getAsString()));
                    channel.add("images", downloader.download(channel.getAsJsonArray("messages"), dir));
                }
            }
        }
        if (result.has("chats")) {
            for (JsonElement element : result.getAsJsonArray("chats")) {
                JsonObject chat = element.getAsJsonObject();
                Path dir = baseDir.resolve("chats").resolve(TeamsImageDownloader.safeName(chat.get("chatId").getAsString()));
                chat.add("images", downloader.download(chat.getAsJsonArray("messages"), dir));
            }
        }
    }

    private static Path parseConfigPath(String[] args) {
        if (args.length == 0) {
            return Path.of("config.properties");
        }
        if (args.length == 2 && args[0].equals("--config")) {
            return Path.of(args[1]);
        }
        throw new IllegalArgumentException("引数は --config PATH のみ指定できます。取得内容は設定ファイルの mail.* / teams.* で指定してください。");
    }
}
