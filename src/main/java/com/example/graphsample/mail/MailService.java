package com.example.graphsample.mail;

import com.example.graphsample.config.AppConfig;
import com.example.graphsample.graph.GraphJsonClient;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.graph.users.item.UserItemRequestBuilder;
import com.microsoft.kiota.RequestInformation;
import java.util.function.Supplier;

/**
 * メール取得処理。
 * 委任アクセスでは /me、アプリケーションアクセスでは /users/{id} のメールボックスを読む。
 * SDK ではどちらも {@link UserItemRequestBuilder} になるため、取得処理は共通で、対象の選び方だけが異なる。
 *
 * <p>結果は SDK のモデルに変換せず、Graph API が返した JSON をそのまま返す ({@link GraphJsonClient})。
 */
public final class MailService {

    /** 一覧で取得するプロパティ。必要なものだけに絞ると応答が軽くなる。 */
    private static final String[] LIST_SELECT = {"id", "subject", "from", "toRecipients",
            "receivedDateTime", "sentDateTime", "isRead", "hasAttachments", "bodyPreview"};

    /** 本文を HTML ではなくテキストで返してもらうためのヘッダー。 */
    private static final String PREFER_TEXT_BODY = "outlook.body-content-type=\"text\"";

    private final GraphJsonClient graph;
    private final UserItemRequestBuilder mailbox;
    private final Supplier<String> mailboxLabel;

    private MailService(GraphJsonClient graph, UserItemRequestBuilder mailbox,
                        Supplier<String> mailboxLabel) {
        this.graph = graph;
        this.mailbox = mailbox;
        this.mailboxLabel = mailboxLabel;
    }

    /**
     * 認証モードに応じた対象メールボックスで MailService を生成する。
     *
     * @param client     Graph クライアント (リクエストの組み立てに使う)
     * @param graph      リクエストを送り、応答 JSON を受け取るクライアント
     * @param authMode   認証モード
     * @param targetUser 取得対象のメールボックスの UPN またはユーザー ID (アプリケーションアクセスのみ。委任アクセスでは使わない)
     * @return MailService
     */
    public static MailService create(GraphServiceClient client, GraphJsonClient graph,
                                     AppConfig.AuthMode authMode, String targetUser) {
        return switch (authMode) {
            // 委任アクセス: サインインしたユーザー自身のメールボックス
            case DEVICE_CODE -> {
                UserItemRequestBuilder me = client.me();
                yield new MailService(graph, me, () -> describeSignedInUser(me));
            }
            // アプリケーションアクセス: 指定ユーザーのメールボックス。
            // Mail.Read のみ付与している場合 /users/{id} の読み取り権限 (User.Read.All) が無いため、
            // ユーザー情報は取得せず指定値をそのまま表示する
            case CLIENT_SECRET, CLIENT_CERTIFICATE -> new MailService(
                    graph, client.users().byUserId(targetUser), () -> targetUser);
        };
    }

    /**
     * 対象メールボックスの表示名を返す (確認用)。
     * device-code モードでは /me を呼んで取得し、アプリケーションアクセスでは指定値をそのまま返す。
     *
     * @return 表示名
     */
    public String describeMailbox() {
        return mailboxLabel.get();
    }

    /**
     * 一覧 API (GET .../mailFolders/{folder}/messages) を呼び、応答 JSON をそのまま返す。
     * 続きがある場合、応答の {@code @odata.nextLink} に次ページの URL が入る。
     *
     * @param criteria 検索条件
     * @return 応答 JSON (整形前)
     * @throws com.microsoft.graph.models.odataerrors.ODataError Graph API がエラーを返した場合
     */
    public String listMessagesJson(MailSearchCriteria criteria) {
        RequestInformation request = mailbox.mailFolders().byMailFolderId(criteria.folder()).messages()
                .toGetRequestInformation(req -> {
                    req.queryParameters.select = LIST_SELECT;
                    req.queryParameters.top = criteria.top();
                    req.queryParameters.filter = criteria.toODataFilter();
                    req.queryParameters.orderby = new String[]{criteria.toODataOrderBy()};
                });
        return graph.send(request);
    }

    /**
     * 個別取得 API (GET .../messages/{id}) を呼び、応答 JSON をそのまま返す。
     * 全プロパティを取得し、本文はテキスト形式で返してもらう。
     *
     * @param messageId メッセージ ID (一覧の "id" の値)
     * @return 応答 JSON (整形前)
     * @throws com.microsoft.graph.models.odataerrors.ODataError Graph API がエラーを返した場合
     */
    public String getMessageJson(String messageId) {
        RequestInformation request = mailbox.messages().byMessageId(messageId)
                .toGetRequestInformation(req -> req.headers.add("Prefer", PREFER_TEXT_BODY));
        return graph.send(request);
    }

    private static String describeSignedInUser(UserItemRequestBuilder me) {
        var user = me.get(req -> req.queryParameters.select =
                new String[]{"displayName", "mail", "userPrincipalName"});
        // 個人アカウントでは mail が null のことがあるため UPN にフォールバック
        String address = user.getMail() != null ? user.getMail() : user.getUserPrincipalName();
        return user.getDisplayName() + " <" + address + ">";
    }
}
