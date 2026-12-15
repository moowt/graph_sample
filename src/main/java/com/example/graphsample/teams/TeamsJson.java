package com.example.graphsample.teams;

import com.example.graphsample.teams.files.TeamsAttachmentDownloader;
import com.example.graphsample.teams.files.TeamsImageDownloader;

/**
 * Teams の取得結果 (標準出力に出す JSON) のキー。
 * 結果を組み立てるクラス ({@link TeamsChannelService} / {@link TeamsChatService} / {@code App}) と、
 * 結果を読んで画像・添付ファイルを保存する処理 ({@code App}) で同じキーを使うため、ここにまとめる。
 *
 * <pre>
 * {"source": "teams", "since": "...",
 *  "teams": [{"teamId": "...",
 *             "channels": [{"channelId": "...", "displayName": "...", "membershipType": "...",
 *                           "messages": [ ... ], "images": [ ... ], "attachments": [ ... ]}]}],
 *  "chats": [{"chatId": "...", "chatType": "...", "topic": "...",
 *             "messages": [ ... ], "images": [ ... ], "attachments": [ ... ]}]}
 * </pre>
 *
 * <p>{@code messages} の中身は Graph API の応答のまま。{@code images} / {@code attachments} の要素の形は、
 * {@link TeamsImageDownloader#download} / {@link TeamsAttachmentDownloader#download} を参照。
 */
public final class TeamsJson {

    /** 取得対象 (値は {@code teams})。 */
    public static final String SOURCE = "source";
    /** 基準日時。 */
    public static final String SINCE = "since";
    /** チャネルメッセージの取得結果 (チームごとの配列)。 */
    public static final String TEAMS = "teams";
    /** チャットメッセージの取得結果 (チャットごとの配列)。 */
    public static final String CHATS = "chats";

    /** チームの ID。 */
    public static final String TEAM_ID = "teamId";
    /** チームのチャネルの配列。 */
    public static final String CHANNELS = "channels";
    /** チャネルの ID。 */
    public static final String CHANNEL_ID = "channelId";
    /** チャネルの表示名。 */
    public static final String DISPLAY_NAME = "displayName";
    /** チャネルの種類 (標準・プライベート・共有)。 */
    public static final String MEMBERSHIP_TYPE = "membershipType";

    /** チャットの ID。 */
    public static final String CHAT_ID = "chatId";
    /** チャットの種類 (1 対 1・グループ・会議)。 */
    public static final String CHAT_TYPE = "chatType";
    /** チャットのトピック (名前)。 */
    public static final String TOPIC = "topic";

    /** チャネル・チャットのメッセージの配列。 */
    public static final String MESSAGES = "messages";
    /** 本文の画像ごとの保存結果。 */
    public static final String IMAGES = "images";
    /** 添付ファイルごとの保存結果。 */
    public static final String ATTACHMENTS = "attachments";

    private TeamsJson() {
    }
}
