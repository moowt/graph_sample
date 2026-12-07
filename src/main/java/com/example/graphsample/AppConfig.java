package com.example.graphsample;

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
 * @param source      取得対象 (メール / Teams のチャネルメッセージ / Teams のチャットメッセージ)
 * @param mail        メールの取得設定 (source=mail のみ。それ以外は null)
 * @param teams       Teams の取得設定 (source=teams-channel / teams-chat のみ。それ以外は null)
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
     * @param targetUser     取得対象のメールボックスの UPN またはユーザー ID (アプリケーションアクセスのみ。委任アクセスでは null)
     * @param searchCriteria 一覧 API の検索条件 (search.* から組み立てる)
     * @param messageId      個別取得するメッセージ ID (search.message-id)。null なら一覧を取得する
     */
    public record MailSettings(String targetUser, MailSearchCriteria searchCriteria, String messageId) {
    }

    /**
     * Teams の取得設定。
     *
     * @param targetIds 取得対象の ID の一覧 (teams-channel ではチーム ID (target.teams)、teams-chat ではユーザー ID または UPN (target.users))
     * @param since     基準日時 (search.since / search.days)
     */
    public record TeamsSettings(List<String> targetIds, Instant since) {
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

    /** 取得対象。取得する API と、対象の指定方法 (target.*) が異なる。 */
    public enum Source {
        /** メール。対象は target.user (委任アクセスではサインインしたユーザー)。 */
        MAIL("mail"),
        /** Teams のチャネルメッセージ。対象は target.teams。アプリケーションアクセスのみ。 */
        TEAMS_CHANNEL("teams-channel"),
        /** Teams のチャットメッセージ。対象は target.users。アプリケーションアクセスのみ。 */
        TEAMS_CHAT("teams-chat");

        private final String key;

        Source(String key) {
            this.key = key;
        }

        /**
         * 設定ファイルでの値 (mail / teams-channel / teams-chat) を返す。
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
            throw new IllegalArgumentException("source は mail / teams-channel / teams-chat のいずれかを指定してください: " + value);
        }
    }

    /**
     * 設定ファイルを読み込み、値を検証する。
     *
     * @param path 設定ファイル (properties 形式) のパス
     * @return 読み込んだ設定
     * @throws IOException ファイルの読み込みに失敗した場合
     * @throws IllegalStateException ファイルが無い、必須項目が無い、または組み合わせが不正な場合
     * @throws IllegalArgumentException cloud / auth.mode / source / search.* の値が不正な場合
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
            case TEAMS_CHANNEL -> new AppConfig(cloud, mode, credentials, source, null,
                    loadTeamsSettings(props, source, "target.teams"));
            case TEAMS_CHAT -> new AppConfig(cloud, mode, credentials, source, null,
                    loadTeamsSettings(props, source, "target.users"));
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

    /** メールの取得設定を読み込む。target.user はアプリケーションアクセスでのみ使う。 */
    private static MailSettings loadMailSettings(Properties props, AuthMode mode) {
        String targetUser = mode.isApplication() ? required(props, "target.user") : null;
        return new MailSettings(targetUser, loadSearchCriteria(props), optional(props, "search.message-id"));
    }

    /** Teams の取得設定を読み込む。対象の ID の一覧と基準日時は必須。 */
    private static TeamsSettings loadTeamsSettings(Properties props, Source source, String targetKey) {
        Instant since = loadSince(props);
        if (since == null) {
            throw new IllegalStateException(
                    "source=" + source.key + " では search.since または search.days で基準日時を指定してください。");
        }
        return new TeamsSettings(requiredList(props, targetKey), since);
    }

    /** search.* を検索条件に変換する。未設定の項目は MailSearchCriteria の既定値になる。 */
    private static MailSearchCriteria loadSearchCriteria(Properties props) {
        MailSearchCriteria.Builder b = MailSearchCriteria.builder();
        String folder = optional(props, "search.folder");
        if (folder != null) {
            b.folder(folder);
        }
        String top = optional(props, "search.top");
        if (top != null) {
            int n = parseInt(top, "search.top");
            if (n < 1 || n > 100) {
                throw new IllegalArgumentException("search.top は 1〜100 で指定してください: " + n);
            }
            b.top(n);
        }
        String order = optional(props, "search.order");
        if (order != null) {
            b.sortOrder(switch (order) {
                case "newest" -> MailSearchCriteria.SortOrder.NEWEST_FIRST;
                case "oldest" -> MailSearchCriteria.SortOrder.OLDEST_FIRST;
                default -> throw new IllegalArgumentException("search.order は newest か oldest を指定してください: " + order);
            });
        }
        Instant since = loadSince(props);
        if (since != null) {
            b.since(since);
        }
        String until = optional(props, "search.until");
        if (until != null) {
            b.until(parseDateTime(until, "search.until"));
        }
        return b.build();
    }

    /**
     * 期間の開始日時を search.since (指定日時) または search.days (直近 N 日) から求める。
     * 両方の指定はエラー。どちらも無ければ null。
     */
    private static Instant loadSince(Properties props) {
        String days = optional(props, "search.days");
        String since = optional(props, "search.since");
        if (days != null && since != null) {
            throw new IllegalArgumentException("search.days と search.since は同時に指定できません。");
        }
        if (since != null) {
            return parseDateTime(since, "search.since");
        }
        if (days != null) {
            int n = parseInt(days, "search.days");
            if (n < 1) {
                throw new IllegalArgumentException("search.days は 1 以上で指定してください: " + n);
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

    /** カンマ区切りの値を一覧にする。空の要素は除く。1 つも無ければエラー。 */
    private static List<String> requiredList(Properties props, String key) {
        List<String> values = Arrays.stream(required(props, key).split(","))
                .map(String::trim)
                .filter(v -> !v.isEmpty())
                .toList();
        if (values.isEmpty()) {
            throw new IllegalStateException("config.properties に " + key + " を設定してください。");
        }
        return values;
    }

    private static String required(Properties props, String key) {
        String value = props.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("config.properties に " + key + " を設定してください。");
        }
        return value.trim();
    }
}
