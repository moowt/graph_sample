package com.example.graphsample;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.microsoft.graph.models.odataerrors.ODataError;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import java.nio.file.Path;

/**
 * Microsoft Graph でメールと Teams のメッセージを取得するサンプル。
 * Graph API の応答 JSON を整形して標準出力に出す (補足情報は標準エラー出力)。
 *
 * <p>取得対象は設定ファイルの source、取得内容 (検索条件・基準日時など) は search.* で指定する。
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
                case TEAMS_CHANNEL -> fetchTeamsChannelMessages(client, graph, config.teams());
                case TEAMS_CHAT -> fetchTeamsChatMessages(client, graph, config.teams(), config.credentials().tenantId());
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
        MailService mail = MailService.create(client, graph, authMode, settings.targetUser());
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

    /** 対象チームのチャネルメッセージを取得し、まとめた JSON を返す。 */
    private static JsonElement fetchTeamsChannelMessages(GraphServiceClient client, GraphJsonClient graph,
                                                         AppConfig.TeamsSettings settings) {
        System.err.println("対象チーム: " + String.join(", ", settings.targetIds()));
        System.err.println("基準日時: " + settings.since() + " (この日時以降に作成されたメッセージ)");
        return new TeamsChannelService(client, graph).fetchMessages(settings.targetIds(), settings.since());
    }

    /** 対象ユーザーのチャットメッセージを取得し、まとめた JSON を返す。 */
    private static JsonElement fetchTeamsChatMessages(GraphServiceClient client, GraphJsonClient graph,
                                                      AppConfig.TeamsSettings settings, String tenantId) {
        System.err.println("対象ユーザー: " + String.join(", ", settings.targetIds()));
        System.err.println("基準日時: " + settings.since() + " (この日時より後に更新されたメッセージ)");
        return new TeamsChatService(client, graph, tenantId).fetchMessages(settings.targetIds(), settings.since());
    }

    private static Path parseConfigPath(String[] args) {
        if (args.length == 0) {
            return Path.of("config.properties");
        }
        if (args.length == 2 && args[0].equals("--config")) {
            return Path.of(args[1]);
        }
        throw new IllegalArgumentException("引数は --config PATH のみ指定できます。検索条件は設定ファイルの search.* で指定してください。");
    }
}
