package com.example.graphsample.config;

import com.example.graphsample.mail.MailSearchCriteria;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

/**
 * config.properties から読み込む設定値。
 *
 * <p>取得対象 ({@link Source}) に応じて、{@code mail} と {@code teams} のどちらか一方だけが設定される (もう一方は null)。
 * 資格情報 ({@link Credentials}) の {@code toString()} はシークレットとパスワードを伏せるため、
 * 設定オブジェクトを表示しても資格情報は出力されない。
 *
 * @param cloud       接続先のクラウド (グローバル版 / 中国版)
 * @param authMode    認証モード
 * @param credentials Entra ID のアプリ登録と資格情報
 * @param source      取得対象 (メール / Teams)
 * @param mail        メールの取得設定 (source=mail のみ。それ以外は null)
 * @param teams       Teams の取得設定 (source=teams のみ。それ以外は null)
 */
public record AppConfig(Cloud cloud, AuthMode authMode, Credentials credentials, Source source,
                        MailSettings mail, TeamsSettings teams) {

    /**
     * Entra ID のアプリ登録と資格情報。
     * {@code toString()} では、クライアントシークレットと証明書のパスワードを伏せる。
     *
     * @param clientId            アプリ登録のクライアント ID
     * @param tenantId            テナント ID (consumers / organizations などの特殊値を含む)
     * @param clientSecret        クライアントシークレット (client-secret モードのみ。それ以外は null)
     * @param certificatePath     証明書ファイルのパス (client-certificate モードのみ。それ以外は null)
     * @param certificatePassword PFX 証明書のパスワード (client-certificate モードで PFX を使う場合のみ。無ければ null)
     */
    public record Credentials(String clientId, String tenantId, String clientSecret,
                              Path certificatePath, String certificatePassword) {

        /**
         * シークレットとパスワードを伏せた文字列を返す。
         *
         * @return 表示用の文字列
         */
        @Override
        public String toString() {
            return "Credentials[clientId=" + clientId + ", tenantId=" + tenantId
                    + ", clientSecret=" + mask(clientSecret) + ", certificatePath=" + certificatePath
                    + ", certificatePassword=" + mask(certificatePassword) + "]";
        }

        private static String mask(String secret) {
            return secret == null ? null : "****";
        }
    }

    /**
     * メールの取得設定。
     *
     * @param user           取得対象のメールボックスの UPN またはユーザー ID (mail.user。アプリケーションアクセスのみ。委任アクセスでは null)
     * @param searchCriteria 一覧 API の検索条件 (mail.* から組み立てる)
     * @param messageId      個別取得するメッセージ ID (mail.message-id)。null なら一覧を取得する
     */
    public record MailSettings(String user, MailSearchCriteria searchCriteria, String messageId) {
    }

    /**
     * Teams の取得設定。チャネル・チャットのうち、対象を指定したものだけを取得する (少なくとも一方は指定されている)。
     *
     * @param channelTeamIds チャネルメッセージを取得するチームの ID (teams.channel.team-ids)。空ならチャネルは取得しない
     * @param chatUsers      チャットメッセージを取得するユーザーの ID または UPN (teams.chat.users)。空ならチャットは取得しない
     * @param since          基準日時 (teams.since / teams.days)
     * @param downloadDir    本文の画像・添付ファイルの保存先 (teams.download-dir)。どれも取得しない場合は null のこともある
     * @param channelFiles   チャネルメッセージの本文の画像・添付ファイルを取得するか (teams.channel.download-*)
     * @param chatFiles      チャットメッセージの本文の画像・添付ファイルを取得するか (teams.chat.download-*)
     */
    public record TeamsSettings(List<String> channelTeamIds, List<String> chatUsers, Instant since,
                                Path downloadDir, FileDownloads channelFiles, FileDownloads chatFiles) {

        /**
         * チャネルメッセージを取得するかどうかを返す。
         *
         * @return チャネルの対象チームが指定されていれば true
         */
        public boolean fetchesChannels() {
            return !channelTeamIds.isEmpty();
        }

        /**
         * チャットメッセージを取得するかどうかを返す。
         *
         * @return チャットの対象ユーザーが指定されていれば true
         */
        public boolean fetchesChats() {
            return !chatUsers.isEmpty();
        }
    }

    /**
     * 本文の画像・添付ファイルを取得するかどうか。チャネル・チャットそれぞれに持つ。
     *
     * @param images      本文に貼った画像を取得するか ({prefix}.download-images)
     * @param attachments 添付ファイル (SharePoint / OneDrive) を取得するか ({prefix}.download-attachments)
     */
    public record FileDownloads(boolean images, boolean attachments) {

        /**
         * どちらかを取得するかどうかを返す。
         *
         * @return 画像または添付ファイルを取得するなら true
         */
        public boolean any() {
            return images || attachments;
        }
    }

    /** 接続先のクラウド。認証とGraphのエンドポイントがクラウドごとに異なる。 */
    public enum Cloud {
        /** グローバル版 Microsoft 365。 */
        GLOBAL("global", "https://login.microsoftonline.com", "https://graph.microsoft.com"),
        /** 21Vianet が運営する中国版 Microsoft 365。 */
        CHINA("china", "https://login.chinacloudapi.cn", "https://microsoftgraph.chinacloudapi.cn");

        private final String key;
        private final String authorityHost;
        private final String graphEndpoint;

        Cloud(String key, String authorityHost, String graphEndpoint) {
            this.key = key;
            this.authorityHost = authorityHost;
            this.graphEndpoint = graphEndpoint;
        }

        /**
         * トークンを発行する Entra ID のエンドポイントを返す。
         *
         * @return 認証エンドポイント (例: {@code https://login.microsoftonline.com})
         */
        public String authorityHost() {
            return authorityHost;
        }

        /**
         * Graph API のエンドポイントを返す。
         *
         * @return Graph のエンドポイント。末尾スラッシュ・バージョンなし (例: {@code https://graph.microsoft.com})
         */
        public String graphEndpoint() {
            return graphEndpoint;
        }

        static Cloud of(String value) {
            for (Cloud c : values()) {
                if (c.key.equalsIgnoreCase(value)) {
                    return c;
                }
            }
            throw new IllegalArgumentException("cloud は global か china を指定してください: " + value);
        }
    }

    /** 認証モード。委任アクセスかアプリケーションアクセスかで、使う資格情報と呼ぶ API が変わる。 */
    public enum AuthMode {
        /** 委任アクセス (ユーザーがサインイン)。個人アカウントはこちら。 */
        DEVICE_CODE("device-code"),
        /** アプリケーションアクセス (サインインなし)。資格情報はクライアントシークレット。企業テナント専用。 */
        CLIENT_SECRET("client-secret"),
        /** アプリケーションアクセス (サインインなし)。資格情報は証明書。企業テナント専用。 */
        CLIENT_CERTIFICATE("client-certificate");

        private final String key;

        AuthMode(String key) {
            this.key = key;
        }

        /**
         * アプリケーションアクセス (サインインなしで /users/{id} を読む) かどうかを返す。
         *
         * @return client-secret / client-certificate なら true、device-code なら false
         */
        public boolean isApplication() {
            return this != DEVICE_CODE;
        }

        static AuthMode of(String value) {
            for (AuthMode m : values()) {
                if (m.key.equalsIgnoreCase(value)) {
                    return m;
                }
            }
            throw new IllegalArgumentException(
                    "auth.mode は device-code / client-secret / client-certificate のいずれかを指定してください: " + value);
        }
    }

    /** 取得対象。設定キーは取得対象ごとの名前空間 (mail.* / teams.*) に分かれる。 */
    public enum Source {
        /** メール。設定は mail.*。 */
        MAIL("mail"),
        /** Teams (チャネルメッセージ・チャットメッセージ)。設定は teams.*。アプリケーションアクセスのみ。 */
        TEAMS("teams");

        private final String key;

        Source(String key) {
            this.key = key;
        }

        /**
         * 設定ファイルでの値 (mail / teams) を返す。
         *
         * @return 設定ファイルでの値
         */
        public String key() {
            return key;
        }

        static Source of(String value) {
            for (Source s : values()) {
                if (s.key.equalsIgnoreCase(value)) {
                    return s;
                }
            }
            throw new IllegalArgumentException("source は mail か teams を指定してください: " + value);
        }
    }

    /**
     * 設定ファイルを読み込み、値を検証する。
     *
     * @param path 設定ファイル (properties 形式) のパス
     * @return 読み込んだ設定
     * @throws IOException ファイルの読み込みに失敗した場合
     * @throws IllegalStateException ファイルが無い、必須項目が無い、または組み合わせが不正な場合
     * @throws IllegalArgumentException cloud / auth.mode / source / mail.* / teams.* の値が不正な場合
     */
    public static AppConfig load(Path path) throws IOException {
        Properties props = read(path);
        Cloud cloud = Cloud.of(props.getProperty("cloud", "global").trim());
        AuthMode mode = AuthMode.of(props.getProperty("auth.mode", "device-code").trim());
        Source source = Source.of(props.getProperty("source", "mail").trim());
        if (source != Source.MAIL && !mode.isApplication()) {
            throw new IllegalStateException("source=" + source.key
                    + " はアプリケーションアクセス (client-secret / client-certificate) でのみ使えます。");
        }
        Credentials credentials = loadCredentials(props, cloud, mode);
        return switch (source) {
            case MAIL -> new AppConfig(cloud, mode, credentials, source, loadMailSettings(props, mode), null);
            case TEAMS -> new AppConfig(cloud, mode, credentials, source, null, loadTeamsSettings(props));
        };
    }

    private static Properties read(Path path) throws IOException {
        if (!Files.exists(path)) {
            throw new IllegalStateException(
                    path.toAbsolutePath() + " が見つかりません。config.properties.example をコピーして作成してください。");
        }
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(path)) {
            props.load(in);
        }
        return props;
    }

    /** アプリ登録と、認証モードに応じた資格情報を読み込む。 */
    private static Credentials loadCredentials(Properties props, Cloud cloud, AuthMode mode) {
        String clientId = required(props, "client.id");
        String tenantId = required(props, "tenant.id");
        if (cloud == Cloud.CHINA && tenantId.equalsIgnoreCase("consumers")) {
            throw new IllegalStateException("中国版には個人用 Microsoft アカウントが無いため、tenant.id=consumers は使えません。");
        }
        if (mode.isApplication() && isConsumerOrMultiTenant(tenantId)) {
            throw new IllegalStateException(
                    "アプリケーションアクセス (" + mode.key + ") では tenant.id に企業テナントの ID を指定してください"
                    + " (consumers / common / organizations は不可)。");
        }
        return switch (mode) {
            case DEVICE_CODE -> new Credentials(clientId, tenantId, null, null, null);
            case CLIENT_SECRET -> new Credentials(clientId, tenantId, required(props, "client.secret"), null, null);
            case CLIENT_CERTIFICATE -> {
                Path certificatePath = Path.of(required(props, "client.certificate.path"));
                if (!Files.isRegularFile(certificatePath)) {
                    throw new IllegalStateException("client.certificate.path の証明書ファイルが見つかりません: "
                            + certificatePath.toAbsolutePath());
                }
                if (!CertificateFormat.isSupported(certificatePath)) {
                    throw new IllegalStateException(
                            "client.certificate.path は .pem / .pfx / .p12 のいずれかを指定してください: " + certificatePath);
                }
                yield new Credentials(clientId, tenantId, null, certificatePath,
                        optional(props, "client.certificate.password"));
            }
        };
    }

    /** メールの取得設定 (mail.*) を読み込む。mail.user はアプリケーションアクセスでのみ使う。 */
    private static MailSettings loadMailSettings(Properties props, AuthMode mode) {
        String user = mode.isApplication() ? required(props, "mail.user") : null;
        return new MailSettings(user, loadSearchCriteria(props), optional(props, "mail.message-id"));
    }

    /**
     * Teams の取得設定 (teams.*) を読み込む。
     * チャネルの対象チーム・チャットの対象ユーザーの少なくとも一方と、基準日時が必須。
     */
    private static TeamsSettings loadTeamsSettings(Properties props) {
        List<String> channelTeamIds = optionalList(props, "teams.channel.team-ids");
        List<String> chatUsers = optionalList(props, "teams.chat.users");
        if (channelTeamIds.isEmpty() && chatUsers.isEmpty()) {
            throw new IllegalStateException(
                    "source=teams では teams.channel.team-ids と teams.chat.users の少なくとも一方を設定してください。");
        }
        Instant since = loadSince(props, "teams");
        if (since == null) {
            throw new IllegalStateException("source=teams では teams.since または teams.days で基準日時を指定してください。");
        }
        FileDownloads channelFiles = new FileDownloads(
                optionalBoolean(props, "teams.channel.download-images"),
                optionalBoolean(props, "teams.channel.download-attachments"));
        FileDownloads chatFiles = new FileDownloads(
                optionalBoolean(props, "teams.chat.download-images"),
                optionalBoolean(props, "teams.chat.download-attachments"));
        String downloadDir = optional(props, "teams.download-dir");
        if (downloadDir == null && (channelFiles.any() || chatFiles.any())) {
            throw new IllegalStateException(
                    "teams.*.download-images / download-attachments を true にする場合は、teams.download-dir で保存先を指定してください。");
        }
        return new TeamsSettings(channelTeamIds, chatUsers, since,
                downloadDir == null ? null : Path.of(downloadDir), channelFiles, chatFiles);
    }

    /** mail.* を検索条件に変換する。未設定の項目は MailSearchCriteria の既定値になる。 */
    private static MailSearchCriteria loadSearchCriteria(Properties props) {
        MailSearchCriteria.Builder b = MailSearchCriteria.builder();
        String folder = optional(props, "mail.folder");
        if (folder != null) {
            b.folder(folder);
        }
        String top = optional(props, "mail.top");
        if (top != null) {
            int n = parseInt(top, "mail.top");
            if (n < 1 || n > 100) {
                throw new IllegalArgumentException("mail.top は 1〜100 で指定してください: " + n);
            }
            b.top(n);
        }
        String order = optional(props, "mail.order");
        if (order != null) {
            b.sortOrder(switch (order) {
                case "newest" -> MailSearchCriteria.SortOrder.NEWEST_FIRST;
                case "oldest" -> MailSearchCriteria.SortOrder.OLDEST_FIRST;
                default -> throw new IllegalArgumentException("mail.order は newest か oldest を指定してください: " + order);
            });
        }
        Instant since = loadSince(props, "mail");
        if (since != null) {
            b.since(since);
        }
        String until = optional(props, "mail.until");
        if (until != null) {
            b.until(parseDateTime(until, "mail.until"));
        }
        return b.build();
    }

    /**
     * 期間の開始日時を {prefix}.since (指定日時) または {prefix}.days (直近 N 日) から求める。
     * 両方の指定はエラー。どちらも無ければ null。
     */
    private static Instant loadSince(Properties props, String prefix) {
        String daysKey = prefix + ".days";
        String sinceKey = prefix + ".since";
        String days = optional(props, daysKey);
        String since = optional(props, sinceKey);
        if (days != null && since != null) {
            throw new IllegalArgumentException(daysKey + " と " + sinceKey + " は同時に指定できません。");
        }
        if (since != null) {
            return parseDateTime(since, sinceKey);
        }
        if (days != null) {
            int n = parseInt(days, daysKey);
            if (n < 1) {
                throw new IllegalArgumentException(daysKey + " は 1 以上で指定してください: " + n);
            }
            return Instant.now().minus(Duration.ofDays(n)).truncatedTo(ChronoUnit.SECONDS);
        }
        return null;
    }

    /** 日付のみ (システムのタイムゾーンの 0 時) またはオフセット付き日時を受け付ける。 */
    private static Instant parseDateTime(String value, String key) {
        try {
            if (value.length() == 10) {
                return LocalDate.parse(value).atStartOfDay(ZoneId.systemDefault()).toInstant();
            }
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(
                    key + " は 2026-10-01 または 2026-10-01T09:00:00+09:00 の形式で指定してください: " + value);
        }
    }

    private static int parseInt(String value, String key) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " は整数で指定してください: " + value);
        }
    }

    private static boolean isConsumerOrMultiTenant(String tenantId) {
        return tenantId.equalsIgnoreCase("consumers")
                || tenantId.equalsIgnoreCase("common")
                || tenantId.equalsIgnoreCase("organizations");
    }

    /** 値を返す。未設定または空なら null。 */
    private static String optional(Properties props, String key) {
        String value = props.getProperty(key);
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** true / false の値。未設定なら false。それ以外の値はエラー。 */
    private static boolean optionalBoolean(Properties props, String key) {
        String value = optional(props, key);
        if (value == null || value.equalsIgnoreCase("false")) {
            return false;
        }
        if (value.equalsIgnoreCase("true")) {
            return true;
        }
        throw new IllegalArgumentException(key + " は true か false を指定してください: " + value);
    }

    /** カンマ区切りの値を一覧にする。空の要素は除く。未設定なら空の一覧。 */
    private static List<String> optionalList(Properties props, String key) {
        String value = optional(props, key);
        if (value == null) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(v -> !v.isEmpty())
                .toList();
    }

    private static String required(Properties props, String key) {
        String value = props.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("config.properties に " + key + " を設定してください。");
        }
        return value.trim();
    }
}
