package com.example.graphsample;

import com.azure.core.credential.TokenCredential;
import com.example.graphsample.AppConfig.Cloud;
import com.azure.identity.ClientCertificateCredentialBuilder;
import com.azure.identity.ClientSecretCredentialBuilder;
import com.azure.identity.DeviceCodeCredentialBuilder;
import com.microsoft.graph.serviceclient.GraphServiceClient;

/** 認証モードに応じて GraphServiceClient を生成する。 */
public final class GraphClientFactory {

    /** 委任アクセスで要求する Graph のアクセス許可。 */
    private static final String[] DELEGATED_PERMISSIONS = {"User.Read", "Mail.Read"};

    private GraphClientFactory() {
    }

    /**
     * 設定に応じた資格情報と接続先で GraphServiceClient を生成する。
     * 認証 (トークン取得) は、最初に API を呼んだ時点で行われる。
     *
     * @param config 設定
     * @return 接続先クラウドの Graph v1.0 に向いたクライアント
     */
    public static GraphServiceClient create(AppConfig config) {
        Cloud cloud = config.cloud();
        GraphServiceClient client = switch (config.authMode()) {
            case DEVICE_CODE -> {
                TokenCredential credential = new DeviceCodeCredentialBuilder()
                        .clientId(config.clientId())
                        .tenantId(config.tenantId())
                        .authorityHost(cloud.authorityHost())
                        // 表示されたURLをブラウザで開き、コードを入力してサインインする。
                        // 標準出力は JSON 専用にするため、標準エラー出力に出す
                        .challengeConsumer(challenge -> System.err.println("\n" + challenge.getMessage() + "\n"))
                        .build();
                yield new GraphServiceClient(credential, delegatedScopes(cloud));
            }
            case CLIENT_SECRET -> {
                TokenCredential credential = new ClientSecretCredentialBuilder()
                        .clientId(config.clientId())
                        .tenantId(config.tenantId())
                        .clientSecret(config.clientSecret())
                        .authorityHost(cloud.authorityHost())
                        .build();
                yield applicationClient(credential, cloud);
            }
            case CLIENT_CERTIFICATE -> {
                // 証明書の秘密鍵で署名したアサーションを送る (秘密鍵そのものは送信しない)
                ClientCertificateCredentialBuilder builder = new ClientCertificateCredentialBuilder()
                        .clientId(config.clientId())
                        .tenantId(config.tenantId())
                        .authorityHost(cloud.authorityHost());
                String path = config.certificatePath().toString();
                switch (CertificateFormat.of(config.certificatePath())) {
                    case PEM -> builder.pemCertificate(path);
                    case PFX -> {
                        builder.pfxCertificate(path);
                        if (config.certificatePassword() != null) {
                            builder.clientCertificatePassword(config.certificatePassword());
                        }
                    }
                }
                yield applicationClient(builder.build(), cloud);
            }
        };
        // SDK の既定はグローバル版の Graph なので、接続先を差し替える
        client.getRequestAdapter().setBaseUrl(cloud.graphEndpoint() + "/v1.0");
        return client;
    }

    /** アプリケーションアクセス用のクライアント。.default で、付与済みのアプリケーション許可をすべて使う。 */
    private static GraphServiceClient applicationClient(TokenCredential credential, Cloud cloud) {
        return new GraphServiceClient(credential, cloud.graphEndpoint() + "/.default");
    }

    /**
     * 委任アクセスのスコープをクラウドの Graph リソース付きで組み立てる。
     * "Mail.Read" のような短縮形はグローバル版の Graph と解釈されるため、完全な形で指定する。
     */
    private static String[] delegatedScopes(Cloud cloud) {
        String[] scopes = new String[DELEGATED_PERMISSIONS.length];
        for (int i = 0; i < scopes.length; i++) {
            scopes[i] = cloud.graphEndpoint() + "/" + DELEGATED_PERMISSIONS[i];
        }
        return scopes;
    }
}
