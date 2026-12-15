# graph_sample

Microsoft Graph API でメールと Teams のメッセージを取得する Java サンプル (ローカル実行用 CLI)。

- **アプリケーションアクセス** (クライアント資格情報フロー) で、ユーザーのサインインなしに指定したメールボックスのメールを取得
- 同じ仕組みで、**Teams のチャネルメッセージ・チャットメッセージ** も取得可能 ([Teams のメッセージを取得する](#teams-のメッセージを取得する))
- 取得対象のメールボックスは、Exchange Online の **RBAC for Applications** でテナント側から限定可能
- 接続先を **グローバル版 / 中国版 (21Vianet)** で切り替え可能
- 参考として、サインインしたユーザー自身のメールを取得する **委任アクセス** (`/me`) にも対応 ([付録](#付録-委任アクセス-me-でサインインしたユーザー自身のメールを取得する))

Microsoft の用語 (Entra ID、アプリの登録、エンタープライズ アプリケーションなど) は [用語集](docs/glossary.md) を参照してください。

## 構成

ソースは `src/main/java/com/example/graphsample/` の下に、パッケージごとに置いています。

| パッケージ | クラス | 役割 |
|---|---|---|
| (直下) | `App` | エントリーポイント。設定の取得対象 (`source`) に応じて取得を行い、応答 JSON を出力 |
| `config` | `AppConfig` | `config.properties` の読み込み・検証 (認証・接続先・取得対象・取得内容)、接続先クラウド (グローバル版 / 中国版) の定義 |
| | `CertificateFormat` | 証明書ファイルの形式 (PEM / PFX) の判定 |
| `graph` | `GraphClientFactory` | 資格情報 (シークレット / 証明書)・接続先クラウドに応じた `GraphServiceClient` の生成 |
| | `GraphJsonClient` | Graph API を呼び、応答 JSON をそのまま受け取る共通処理 (ページング・Prefer ヘッダー・スキップするエラーの判定の補助を含む) |
| `mail` | `MailService` | メール取得 (`/users/{mail.user}` のメールボックスを読む。委任アクセスでは `/me`) |
| | `MailSearchCriteria` | 一覧の検索条件 (フォルダー・期間・並び順・件数) |
| `teams` | `TeamsChannelService` | Teams のチャネルメッセージ取得 (対象チームの全チャネルから、基準日時以降に作成された投稿・返信を取得) |
| | `TeamsChatService` | Teams のチャットメッセージ取得 (対象ユーザーのチャットから、基準日時より後に更新されたメッセージを取得) |
| | `TeamsJson` | Teams の取得結果 (出力 JSON) のキー |
| `teams.files` | `TeamsImageDownloader` | Teams のメッセージの本文に貼った画像の取得・保存 |
| | `TeamsAttachmentDownloader` | Teams のメッセージの添付ファイル (SharePoint / OneDrive) の取得・保存 |
| | `FileDownloadResult` | 本文の画像・添付ファイルの取得結果 (`status` / `reason` の値) と、取得できなかった場合の扱い (スキップ / 失敗) |
| `storage` | `FileStorage` / `LocalFileStorage` | 本文の画像・添付ファイルの保存先 (インターフェースと、ローカルのフォルダーに保存する実装) |
| | `FileStorageException` | 保存先への書き込みの失敗 |
| | `StorageKeys` | 保存先のキー (保存先の中での相対パス) の組み立て |

使用ライブラリ: [Microsoft Graph Java SDK](https://github.com/microsoftgraph/msgraph-sdk-java) v6、Azure Identity

### 処理の流れ

1. クライアント ID と資格情報 (クライアントシークレットまたは証明書) で Entra ID からアクセストークンを取得する (ユーザーのサインインは不要)
2. トークンを `Authorization: Bearer ...` ヘッダーに付けて Graph API を呼ぶ

どちらもライブラリが行うため、コード上にトークン取得やヘッダー組み立ての処理はありません。

## 前提

- Java 17 以上
- Maven 3.9 以上
- Exchange Online のメールボックスがある Entra ID テナント
  - 取得対象のユーザーに Exchange Online のライセンス (Exchange Online (Plan 1) など) が割り当てられていること
- テナントの管理者権限 (アクセス許可への管理者の同意、Exchange Online PowerShell の操作に必要)

## 手順 1: アプリ登録

[Microsoft Entra 管理センター](https://entra.microsoft.com) で、メールボックスがあるテナントの管理者としてサインインし、
**アプリの登録 → 新規登録** を開きます。

| 項目 | 設定 |
|---|---|
| 名前 | 任意 (例: `graph-mail-sample`) |
| サポートされているアカウントの種類 | **この組織ディレクトリのみ** (シングルテナント) |
| リダイレクト URI | 不要 |

登録後、**概要** の次の 2 つを控えます。

- アプリケーション (クライアント) ID
- ディレクトリ (テナント) ID

## 手順 2: 資格情報の作成

アプリ自身を証明する資格情報を、次のどちらかで用意します。

| 資格情報 | 特徴 | `auth.mode` |
|---|---|---|
| **2-A. クライアントシークレット** | ポータルで発行する文字列。準備は簡単だが、文字列が漏れると誰でもアプリになりすませる | `client-secret` |
| **2-B. 証明書** | 秘密鍵で署名して認証する。秘密鍵は送信されず、シークレットより安全 (本番向け) | `client-certificate` |

### 2-A. クライアントシークレット

**証明書とシークレット** → **新しいクライアント シークレット** で作成します。

- 作成直後に表示される **「値」** を控えます (隣の「シークレット ID」ではありません)。値は **この画面でしか表示されません**。
- 有効期限が切れると認証できなくなります。検証用なら短めの期限にし、不要になったら削除してください。

### 2-B. 証明書

1. 証明書 (秘密鍵と公開鍵のペア) を作成します。Entra ID は自己署名証明書で問題ありません。

   OpenSSL の場合:

   ```bash
   # 秘密鍵 (key.pem) と証明書 (cert.crt) を作成 (有効期間 365 日)
   openssl req -x509 -newkey rsa:2048 -nodes -keyout key.pem -out cert.crt -days 365 -subj "/CN=graph-mail-sample"

   # アプリで使うファイル: PEM (秘密鍵 + 証明書を 1 ファイルに結合)
   cat key.pem cert.crt > app.pem

   # PFX を使う場合 (パスワードで保護できる)
   openssl pkcs12 -export -out app.pfx -inkey key.pem -in cert.crt
   ```

   Windows (PowerShell) の場合:

   ```powershell
   $cert = New-SelfSignedCertificate -Subject "CN=graph-mail-sample" -CertStoreLocation "Cert:\CurrentUser\My" `
       -KeyExportPolicy Exportable -KeySpec Signature -KeyLength 2048 -NotAfter (Get-Date).AddYears(1)
   Export-Certificate -Cert $cert -FilePath cert.cer                                        # アップロード用 (公開鍵のみ)
   Export-PfxCertificate -Cert $cert -FilePath app.pfx -Password (Read-Host -AsSecureString) # アプリで使う (秘密鍵を含む)
   ```

2. アプリ登録の **証明書とシークレット** → **証明書** → **証明書のアップロード** で、**公開鍵のみのファイル** (`cert.crt` / `cert.cer`) をアップロードします。
   - 秘密鍵を含むファイル (`key.pem` / `app.pem` / `app.pfx`) はアップロードしないでください。
3. アプリで使うファイル (`app.pem` または `app.pfx`) を、実行環境に安全に置きます。

注意点:

- **PEM** は秘密鍵を暗号化せずに含むため、ファイルのアクセス権限を本人のみに制限してください (`chmod 600 app.pem` など)。パスワードで保護したい場合は **PFX** を使います。
- 証明書にも有効期限があります。期限前に新しい証明書をアップロードし、アプリ側のファイルを差し替えてから古い証明書を削除すれば、止めずに切り替えられます (アプリ登録には複数の証明書を登録できます)。
- 秘密鍵ファイルは `.gitignore` 済み (`*.pem` / `*.pfx` / `*.p12` / `*.key`) ですが、リポジトリの外に置くことを推奨します。

## 手順 3: メールボックスへのアクセス権の付与

アプリにメールの読み取り権限を与えます。方法は 2 つあります。

| 方法 | 読めるメールボックス | 用途 |
|---|---|---|
| **3-A. Entra ID でアプリケーションの許可を付与** | **テナント内の全メールボックス** | 動作確認用 |
| **3-B. Exchange Online の RBAC for Applications で付与** | スコープで指定したメールボックスのみ | **本番 (推奨)** |

> **注意**: 3-A と 3-B は **足し算 (OR)** で評価されます。3-B で絞る場合、3-A の許可が残っていると全メールボックスが読めてしまうため、**3-A の許可は外してください**。

### 3-A. Entra ID でアプリケーションの許可を付与 (動作確認用)

1. アプリ登録の **API のアクセス許可** → **アクセス許可の追加** → **Microsoft Graph** → **アプリケーションの許可** (「委任されたアクセス許可」ではない方)
2. `Mail.Read` を追加
3. **「<テナント名> に管理者の同意を与えます」** を押し、状態が緑のチェックになることを確認

### 3-B. RBAC for Applications で対象メールボックスを限定 (本番推奨)

アプリに与える権限を Entra ID ではなく **Exchange Online 側** で付与し、対象メールボックスをスコープで限定します。
(従来の Application Access Policy の後継となる方式です。) アプリのコード・設定は変更不要です。

- 絞り込みの単位は **メールボックス (人・共有メールボックス)** です。フォルダー単位では絞れません。
- 3-A の許可を付けている場合は、先に外してください (上記の注意を参照)。

Exchange Online PowerShell で実行します。

```powershell
Install-Module ExchangeOnlineManagement   # 初回のみ
Connect-ExchangeOnline                     # ブラウザで管理者としてサインイン

# 0. 組織のカスタマイズを有効化 (テナントで初回のみ。新しいテナントでは必須)
if ((Get-OrganizationConfig).IsDehydrated) { Enable-OrganizationCustomization }

# 1. アプリのサービスプリンシパルを Exchange に登録
#    ObjectId は「エンタープライズ アプリケーション」側のオブジェクト ID (アプリ登録のオブジェクト ID ではない)
New-ServicePrincipal -AppId <クライアントID> -ObjectId <エンタープライズアプリのオブジェクトID> -DisplayName "graph-mail-sample"

# 2. 許可するメールボックスに目印を付け、それを条件にスコープを作成
Set-Mailbox -Identity allowed@contoso.onmicrosoft.com -CustomAttribute1 "GraphMailAllowed"
New-ManagementScope -Name "GraphMailAllowed" -RecipientRestrictionFilter "CustomAttribute1 -eq 'GraphMailAllowed'"

# 3. スコープ付きで "Application Mail.Read" ロールを割り当て
New-ManagementRoleAssignment -App <クライアントID> -Role "Application Mail.Read" -CustomResourceScope "GraphMailAllowed"

# 4. 確認 (InScope が True / False になる)
Test-ServicePrincipalAuthorization -Identity <クライアントID> -Resource allowed@contoso.onmicrosoft.com
Test-ServicePrincipalAuthorization -Identity <クライアントID> -Resource denied@contoso.onmicrosoft.com
```

- 反映までキャッシュにより **30 分〜2 時間程度** かかることがあります。
- 検証用の「許可しない」メールボックスには、ライセンス不要の **共有メールボックス** が使えます。
- 対象を部署単位で管理したい場合は、`-CustomResourceScope` の代わりに管理単位 (`-RecipientAdministrativeUnitScope`) も使えます。

**つまずきやすい点**

- **組織のカスタマイズの有効化 (手順 0)**: 新しいテナントでは、`New-ManagementScope` が
  「`Enable-OrganizationCustomization` を先に実行する必要がある」というエラーで失敗します。
  - `Enable-OrganizationCustomization` は、テナントへの反映に時間がかかります (数十分〜数時間)。
  - 実行直後に同じエラーが出る場合は、時間を置いてから手順 2 以降を再実行してください。
- **PowerShell へのサインイン方法**: PC のブラウザでサインインする、通常の `Connect-ExchangeOnline` を使います。
  - デバイスコード方式 (`Connect-ExchangeOnline -Device`) は、セキュリティの既定値群が有効なテナントではブロックされ、`AADSTS530035` になります (2026 年 7 月以降に作成されたテナントは既定でブロック)。
  - PC がなくデバイスコード方式を使う場合は、作業中だけセキュリティの既定値群を一時的に無効にし、終わったらすぐに有効に戻します (検証用テナントに限ってください)。
- **3-A の許可の外し方**: アプリ登録の **API のアクセス許可** で、`Mail.Read` の行の「…」から **管理者の同意を取り消す** → **アクセス許可の削除** の順に行います。
  - 削除だけでは付与済みの同意が残ることがあります。**エンタープライズ アプリケーション** → アプリ → **アクセス許可** に `Mail.Read` が残っていないことを確認してください。
- **RBAC で読めていることの確認**:
  - `Test-ServicePrincipalAuthorization` で、許可したメールボックスが `InScope = True`、それ以外が `False` になること。
  - アプリで、許可したメールボックスは取得でき、それ以外は `403 ErrorAccessDenied` になること。
  - 3-A の許可を外した後のアクセストークンに、`roles` クレーム (Entra ID のアプリケーションの許可) が含まれないこと。

## 手順 4: 設定ファイル

```bash
cp config.properties.example config.properties
```

`config.properties` を編集します (`.gitignore` 済み。資格情報を含むためコミットしないこと)。

クライアントシークレット (手順 2-A) の場合:

```properties
auth.mode=client-secret
client.id=<手順1のクライアントID>
tenant.id=<手順1のテナントID>
client.secret=<手順2-Aのシークレットの値>
mail.user=user@contoso.onmicrosoft.com
```

証明書 (手順 2-B) の場合:

```properties
auth.mode=client-certificate
client.id=<手順1のクライアントID>
tenant.id=<手順1のテナントID>
# PEM (秘密鍵 + 証明書) または PFX / P12
client.certificate.path=/path/to/app.pem
# PFX にパスワードを付けた場合のみ
client.certificate.password=
mail.user=user@contoso.onmicrosoft.com
```

`mail.user` には、取得対象のメールボックスの UPN (またはユーザー ID) を指定します。

## 手順 5: 実行

Graph API の応答 JSON を整形して **標準出力** に出します。
メールボックス名・検索条件などの補足情報は **標準エラー出力** に出るため、
`> result.json` でリダイレクトすると JSON だけを保存できます。

```bash
mvn -q compile exec:java                                        # ./config.properties を使う
mvn -q compile exec:java -Dexec.args="--config other.properties" # 別の設定ファイルを使う
```

取得内容は `config.properties` の `mail.*` で指定します (`mail.user` 以外はすべて任意)。

```properties
# 直近7日間の受信トレイを新しい順に10件
mail.folder=inbox
mail.days=7
mail.order=newest
mail.top=10

# 期間を指定して古い順に (mail.days は空にする)
mail.days=
mail.since=2026-10-01
mail.until=2026-10-05
mail.order=oldest

# 個別取得 (指定すると一覧ではなく個別取得 API を呼ぶ。ID は一覧の "id" の値)
mail.message-id=AAMkAGMwMjZmNGYx...
```

RBAC (手順 3-B) の確認は、`mail.user` を許可したメールボックス / 許可していないメールボックスに切り替えて実行します。
許可していない場合は `403 ErrorAccessDenied` になります。

### 呼び出す API と出力

| 実行内容 | 呼び出す API | 出力 |
|---|---|---|
| 一覧 (既定) | `GET /users/{mail.user}/mailFolders/{folder}/messages` | 応答 JSON そのまま (`value` 配列。続きがあれば `@odata.nextLink`) |
| 個別 (`mail.message-id` を指定) | `GET /users/{mail.user}/messages/{id}` | 応答 JSON そのまま (全プロパティ。本文はテキスト形式) |

- 一覧は `$select` で主要プロパティ (件名・差出人・宛先・受信/送信日時・既読・添付有無・プレビュー) に絞っています。
- 日時の条件と並び順には `receivedDateTime` を使います。Exchange はこの値を、受信メールでは受信日時、送信済みメールでは送信日時 (送信済みアイテムに入った日時) に設定するため、受信・送信を区別せず「メールの日時」として扱えます。
- 本文は `Prefer: outlook.body-content-type="text"` ヘッダーでテキスト形式にしています (HTML で欲しい場合はヘッダーを外す)。

一覧の出力例:

```json
{
  "@odata.context": "https://graph.microsoft.com/v1.0/$metadata#users('...')/mailFolders('inbox')/messages(id,subject,...)",
  "value": [
    {
      "@odata.etag": "W/\"CQAAABYAAAA...\"",
      "id": "AAMkAGMwMjZmNGYx...",
      "receivedDateTime": "2026-10-03T09:51:04Z",
      "sentDateTime": "2026-10-03T09:50:47Z",
      "hasAttachments": false,
      "subject": "テスト",
      "bodyPreview": "メール受信確認\r\n\r\ntest",
      "isRead": true,
      "from": {
        "emailAddress": {
          "name": "Taro Yamada",
          "address": "taro@example.com"
        }
      },
      "toRecipients": [ ... ]
    }
  ]
}
```

### 取得内容の設定 (`mail.*`)

引数は `--config PATH` (設定ファイルの指定) のみです。取得内容はすべて `config.properties` で指定します。
未記載または空欄の項目は既定値になります。

| キー | 説明 | 既定値 |
|---|---|---|
| `mail.folder` | `inbox` / `sentitems` / `drafts` / `deleteditems` / `archive` / `junkemail` またはフォルダー ID | `inbox` |
| `mail.days` | 直近 N 日以内のメールに絞り込む (`mail.since` と同時指定不可) | 絞り込みなし |
| `mail.since` | この日時以降 (`2026-10-01` または `2026-10-01T09:00:00+09:00`。日付のみはシステムのタイムゾーンの 0 時) | - |
| `mail.until` | この日時より前 (形式は `mail.since` と同じ) | - |
| `mail.order` | 並び順。`newest` (新しい順) / `oldest` (古い順) | `newest` |
| `mail.top` | 取得件数 (1〜100) | `10` |
| `mail.message-id` | 個別取得 API で取得するメッセージ ID。指定すると他の検索条件 (`mail.folder` など) は使わない | - |

### プログラムから検索条件を指定する

設定ファイルの `mail.*` の検索条件は `MailSearchCriteria` (検索条件オブジェクト) に変換して `MailService` に渡しています。
プロダクトのコードからは、ビルダーで直接組み立てて使えます。

```java
MailSearchCriteria criteria = MailSearchCriteria.builder()
        .folder("inbox")                                   // 既定: inbox
        .since(Instant.parse("2026-10-01T00:00:00Z"))      // この日時以降
        .until(Instant.parse("2026-10-08T00:00:00Z"))      // この日時より前
        // .withinLast(Duration.ofDays(7))                 // 直近7日 (since の代わり)
        .sortOrder(MailSearchCriteria.SortOrder.NEWEST_FIRST) // 既定: 新しい順
        .top(20)                                           // 既定: 10 (1〜100)
        .build();

String json = mailService.listMessagesJson(criteria);
```

## Teams のメッセージを取得する

`source=teams` を指定すると、Teams のチャネルメッセージとチャットメッセージのうち、対象を指定したものを取得します (両方でも、片方だけでも可)。
アプリケーションアクセス (`client-secret` / `client-certificate`) でのみ使えます。
処理の考え方は [Teams メッセージ取得の設計メモ](docs/teams-message-retrieval-design.md)、Teams の権限や API の全体像は [Teams データ取得の概要](docs/graph-teams-access-overview.md) を参照してください。

| 取得するもの | 対象の指定 | 取得するメッセージ |
|---|---|---|
| チャネルメッセージ | `teams.channel.team-ids` (チーム ID) | 指定したチームの全チャネル (読める権限があるもの) で、基準日時以降に **作成された** 投稿・返信 |
| チャットメッセージ | `teams.chat.users` (ユーザー ID または UPN) | 指定したユーザーが参加しているチャット (1 対 1・グループ・会議) で、基準日時より後に **更新された** メッセージ |

### 設定

```properties
source=teams
auth.mode=client-secret
client.id=<クライアントID>
tenant.id=<テナントID>
client.secret=<シークレットの値>
# チャネルメッセージを取得するチームの ID (カンマ区切り。不要なら空欄)
teams.channel.team-ids=e01f82c1-0000-0000-0000-000000000000
# チャットメッセージを取得するユーザー (カンマ区切り。不要なら空欄)
teams.chat.users=user1@contoso.onmicrosoft.com,user2@contoso.onmicrosoft.com
# 基準日時 (どちらか一方を指定)
teams.since=2026-12-01
# teams.days=1
# 本文の画像・添付ファイルの取得 (任意。既定はすべて取得しない)
# teams.download-dir=./teams-files
# teams.channel.download-images=true
# teams.channel.download-attachments=true
# teams.chat.download-images=true
# teams.chat.download-attachments=true
```

| キー | 説明 |
|---|---|
| `source` | `teams` を指定する (既定は `mail`) |
| `teams.channel.team-ids` | チャネルメッセージを取得するチームの ID (カンマ区切り)。チーム ID は、Teams の「チームへのリンクを取得」で得られる URL の `groupId` で確認できる |
| `teams.chat.users` | チャットメッセージを取得するユーザーの ID または UPN (カンマ区切り) |
| `teams.since` / `teams.days` | 基準日時。どちらか一方が必須 (形式は `mail.since` / `mail.days` と同じ) |
| `teams.channel.download-images` / `teams.channel.download-attachments` | チャネルの本文に貼った画像 / 添付ファイルを取得するか (`true` / `false`、既定 `false`) ([本文の画像・添付ファイルの保存](#本文の画像添付ファイルの保存)) |
| `teams.chat.download-images` / `teams.chat.download-attachments` | チャットの本文に貼った画像 / 添付ファイルを取得するか (`true` / `false`、既定 `false`) |
| `teams.download-dir` | 本文の画像・添付ファイルを保存するフォルダー。上のいずれかを `true` にする場合は必須 |

- `teams.channel.team-ids` と `teams.chat.users` は、指定したものだけを取得する。少なくとも一方は必須。

### アクセス権の付与

チャネルメッセージ:

| 方法 | 設定 | 読める範囲 |
|---|---|---|
| Entra ID のアプリケーションの許可 (動作確認用) | アプリ登録の **API のアクセス許可** → Microsoft Graph → **アプリケーションの許可** で `Channel.ReadBasic.All` と `ChannelMessage.Read.All` を追加し、管理者の同意を与える | テナント内の全チーム |
| RSC (本番推奨) | `ChannelSettings.Read.Group` と `ChannelMessage.Read.Group` を宣言した Teams アプリを作成し、対象のチームに追加する ([概要の 3.2](docs/graph-teams-access-overview.md) を参照)。アプリケーションの許可は付与しない | アプリを追加したチーム |

チャットメッセージ:

| 方法 | 設定 | 本文を読める範囲 |
|---|---|---|
| Entra ID のアプリケーションの許可 (動作確認用) | **アプリケーションの許可** で `Chat.Read.All` を追加し、管理者の同意を与える | テナント内の全チャット |
| 一覧はアプリケーションの許可、本文は RSC (本番推奨) | **アプリケーションの許可** で `Chat.ReadBasic.All` (チャットの一覧とメンバーだけで、本文は読めない) を追加して管理者の同意を与え、`ChatMessage.Read.Chat` を宣言した Teams アプリを対象のチャットに追加する | アプリを追加したチャット |

- RSC の Teams アプリは、アプリ登録のクライアント ID に紐付ける。どちらの方法でも、アプリ登録と資格情報 (手順 1・2) は共通。チャネル用・チャット用の権限は、1 つの Teams アプリにまとめて宣言できる。
- プライベートチャネル・共有チャネルは、RSC ではチームに追加しただけでは読めない。チャネルにもアプリを追加する (追加していないチャネルはスキップされる)。
- RSC でチャットを読む場合、対象ユーザーが新しいチャットを始めるたびに、そのチャットへのアプリの追加が必要になる。1 対 1 チャットで RSC が使えるかは未確認 (設計メモの 6 章を参照)。
- Teams を利用するには、利用者に Teams のライセンス (Teams を含むプラン) が割り当てられている必要がある。
- 添付ファイルを取得する場合は、ファイルを読む権限 (`Files.Read.All`) が別に必要 ([本文の画像・添付ファイルの保存](#本文の画像添付ファイルの保存) を参照)。

### 動作 (チャネルメッセージ)

| 処理 | 呼び出す API |
|---|---|
| チャネルの一覧 | `GET /teams/{team-id}/channels` |
| 投稿と返信の一覧 (新しい順) | `GET /teams/{team-id}/channels/{channel-id}/messages?$top=50&$expand=replies` |
| 返信の続き (1 つの投稿の返信が 200 件を超える場合) | 投稿の `replies@odata.nextLink` |

- 投稿の一覧は、スレッド内で最後に投稿・返信が作成された日時の新しい順に返るため、その日時が基準日時より前のスレッドが出たところで取得をやめる。
- 基準日時以降に **作成された** 投稿・返信を出力する。作成後の編集・削除・リアクションの変化は拾わない。取得時点で削除済みのメッセージは出力しない。
- 権限のないチャネル (アプリを追加していないプライベートチャネルなど) や存在しないチームは、スキップして標準エラー出力に表示する。
- すべての API に `Prefer: include-unknown-enum-members` ヘッダーを付ける (システムメッセージや共有チャネルの種類を正しく受け取るため)。

### 動作 (チャットメッセージ)

| 処理 | 呼び出す API |
|---|---|
| ユーザーのチャットの一覧 | `GET /users/{user-id}/chats?$top=50` |
| チャットのメッセージ (最終更新日時の新しい順) | `GET /chats/{chat-id}/messages?$top=50&$orderby=lastModifiedDateTime desc&$filter=lastModifiedDateTime gt {基準日時}` |

- 複数の対象ユーザーが参加するチャットは、1 回だけ取得する (チャット ID で重複を除く)。
- 他テナントのチャット (`tenantId` が `tenant.id` と異なるもの) は除外する (`tenant.id` が GUID の場合)。自分とのチャットは一覧に返らないため取得されない。
- メッセージを読む権限のないチャット (アプリを追加していないチャットなど) や存在しないユーザーは、スキップして標準エラー出力に表示する。存在しないユーザー ID (GUID) は、エラーにならず 0 件になる場合がある。
- 最終更新日時で絞り込むため、新しく作成されたメッセージに加えて、基準日時より前に作成され、基準日時より後に編集・削除・リアクションがあったメッセージも出力する。区別は次のとおり。
  - `createdDateTime` が基準日時以降: 新しいメッセージ
  - `createdDateTime` が基準日時より前: 既存のメッセージの更新 (編集は `lastEditedDateTime` が更新される)
  - `deletedDateTime` あり: 削除されたメッセージ (本文は空)
- システムメッセージ (`messageType` が `systemEventMessage`) も含む。
- チャットの参加者が対象ユーザーだけとは限らない。対象外の社員やゲストの発言も、同じチャットのメッセージとして出力される。

### 本文の画像・添付ファイルの保存

チャネル・チャットそれぞれで、本文に貼った画像と添付ファイルを取得するかを設定できます (既定はすべて取得しない)。
取得したファイルは `teams.download-dir` の下に保存し、出力の各チャネル・チャットに結果の一覧を追加します (メッセージ自体は加工しない)。

```properties
teams.download-dir=./teams-files
teams.channel.download-images=true          # チャネルの本文に貼った画像
teams.channel.download-attachments=true     # チャネルの添付ファイル
teams.chat.download-images=true             # チャットの本文に貼った画像
teams.chat.download-attachments=false       # チャットの添付ファイル
```

**本文に貼った画像** (`images`)

- 本文の HTML の `<img src=".../hostedContents/{id}/$value">` の URL を Graph API で呼ぶ。画像はメッセージと一体で保存されているため、メッセージを読む権限で取得でき、追加の権限は不要 (チャットの画像を RSC の権限で取得できるかは未確認)。
- キー (保存先の中での相対パス) は `channels/{チーム ID}/{チャネル ID}/{メッセージ ID}-{メッセージ内の連番}{拡張子}` と `chats/{チャット ID}/...` (拡張子は本文の `alt` の元のファイル名から付ける)。
- 取得できない画像はスキップし、結果に理由 (`reason`) を記録して標準エラー出力にも表示する。理由は `inaccessible` (403。権限がない)、`not-found` (404。見つからない)、`unsupported` (400)。

**添付ファイル** (`attachments`)

- `attachments` のうち `contentType` が `reference` (SharePoint / OneDrive のファイルへのリンク) のものを取得する。転送されたメッセージ・カードなどは対象外。
- 処理: `contentUrl` を共有 ID に変換 → ドライブのアイテムを取得 (`GET /shares/{共有 ID}/driveItem`) → 本体をダウンロード (`GET /drives/{driveId}/items/{itemId}/content`)。チャネル (SharePoint) とチャット (OneDrive) で同じ手順になる。
- **ファイルを読む権限が別に必要**: アプリケーションの許可で `Files.Read.All` を追加し、管理者の同意を与える (テナント内の全ての SharePoint・OneDrive を読める権限のため、本番での扱いは設計メモの 4.6 を参照)。
- キーは `attachments/{driveId}/{itemId}/{ファイル名}` (ファイルごと)。同じファイルが複数のメッセージに添付されていても、1 回の実行では 1 回だけダウンロードして保存し、各メッセージの結果は同じキーを指す。
- 100 MB を超えるファイルはダウンロードしない。
- 取得できないものはスキップし、結果に理由を記録して標準エラー出力にも表示する。

| `reason` | 意味 |
|---|---|
| `too-large` | 100 MB を超える |
| `inaccessible` | 403。権限がない、またはファイルが無い (共有 ID で解決できない場合、Graph は両者を区別せず 403 を返す) |
| `not-found` | 404 |
| `unsupported` | SharePoint / OneDrive 以外へのリンク (チームに追加した Box などのクラウド ストレージ サービスのファイル)、ファイル以外 (フォルダーなど) へのリンク、400 |

- `unsupported` のリンクについて: チームのファイルの保存先は SharePoint のまま変わらない。Teams 管理センターの [Teams 設定] > [ファイル] で許可されていると、Box・Dropbox・Google ドライブ・Citrix ファイル・Egnyte を、チーム内のクラウド ストレージ サービスとして追加でき、そこにあるファイルもメッセージで共有できる。このファイルは各サービス側にあり、Graph API では取得できない。

- 本体は、テナントの SharePoint (`{テナント名}.sharepoint.com`)・OneDrive (`{テナント名}-my.sharepoint.com`) にリダイレクトされてダウンロードされる。外向きの通信先を制限している環境では、これらのホストの許可が必要。
- 取得できるのは、投稿の時点ではなく現在の内容 (添付ファイルはファイルへのリンクのため)。

**共通**

- 結果の `status` は次の 3 つ。

| `status` | 意味 | 追加の項目 |
|---|---|---|
| `saved` | 保存した | `key` / `location` |
| `skipped` | 何度実行しても取得できない (権限がない・見つからない・対象外のリンクなど) | `reason` |
| `failed` | 一時的なエラー (サーバー側のエラー (500 など)・通信エラー) で取得できなかった。再実行すれば取得できる可能性がある | `error` (例: `HTTP 500 generalException`) |

- スキップ・失敗したものは記録して標準エラー出力にも表示し (`スキップ: ...` / `失敗: ...`)、ほかのファイルの取得を続ける。メッセージの取得 (チャネル・チャット) のエラーは、今までどおり処理全体を止める (取り漏れを黙って出さないため)。
- `failed` のファイルは、翌日以降の実行では取り直されない (基準日時より前のメッセージは対象外になるため)。運用で取り直す場合は、`failed` の記録をもとに別途取得する必要がある。
- 保存先への書き込みに失敗した場合 (ディスクの空き不足など) は、どのファイルでも同じように失敗するため、処理全体を止める。
- 保存は、すべて成功するか、何も残さない。ローカルでは同じフォルダーの一時ファイル (`.tmp-*.part`) に書き、最後まで書けてから名前を変えて置き換える。途中で失敗した場合は一時ファイルを消すため、書きかけのファイルは残らず、前回保存したファイルも壊さない。
- ファイルはメモリにすべて読み込まず、ストリームで保存先に書き込む。
- 保存先は `FileStorage` (インターフェース) で切り替えられる。現在の実装はローカルのフォルダー (`LocalFileStorage`。`teams.download-dir` の下にキーのとおり保存) だけ。オブジェクトストレージに置く場合は、キーをそのままオブジェクトのキーに使う実装を追加する。
- ID に含まれる `:` や `@` などは `_` に置き換える。ファイル名の日本語はそのまま使うため、OS のロケールが UTF-8 でない環境 (`LANG` が未設定の Linux コンテナーなど) では保存に失敗する。その場合は `LANG=C.UTF-8` などを設定して実行する。

```json
"images": [
  { "messageId": "1796361547719", "src": "https://graph.microsoft.com/v1.0/teams/.../hostedContents/.../$value", "alt": "IMG_4438.jpeg",
    "status": "saved", "key": "channels/e01f82c1-.../19_776e78c2..._thread.tacv2/1796361547719-1.jpeg",
    "location": "/path/to/teams-files/channels/e01f82c1-.../19_776e78c2..._thread.tacv2/1796361547719-1.jpeg" },
  { "messageId": "1796400000001", "src": "https://graph.microsoft.com/v1.0/teams/.../hostedContents/.../$value", "alt": "image.png",
    "status": "skipped", "reason": "not-found" }
],
"attachments": [
  { "messageId": "1796359582278", "attachmentId": "1f8fafc6-...", "name": "資料.pdf", "contentUrl": "https://contoso.sharepoint.com/sites/.../資料.pdf",
    "status": "saved", "driveId": "b!VqY8...", "itemId": "01SKXROK...", "size": 1405340,
    "key": "attachments/b_VqY8.../01SKXROK.../資料.pdf", "location": "/path/to/teams-files/attachments/b_VqY8.../01SKXROK.../資料.pdf" },
  { "messageId": "1796400000000", "attachmentId": "...", "name": "録画.mp4", "contentUrl": "https://contoso-my.sharepoint.com/personal/.../録画.mp4",
    "status": "skipped", "driveId": "b!PBIv...", "itemId": "01LKLPLE...", "size": 524288000, "reason": "too-large" },
  { "messageId": "1796400000001", "attachmentId": "...", "name": "議事録.docx", "contentUrl": "https://contoso.sharepoint.com/sites/.../議事録.docx",
    "status": "failed", "driveId": "b!VqY8...", "itemId": "01SKXROL...", "size": 52311, "error": "HTTP 500 generalException" }
]
```

### 出力

1 回の実行で複数の API を呼ぶため、結果を 1 つの JSON にまとめて出力します。
チャネルメッセージはチーム → チャネル → メッセージの階層で `teams` に、チャットメッセージはチャットごとに `chats` に入ります。
指定しなかった方のキーは出力しません。

- `messages` には、Graph API が返したメッセージをそのまま入れます (値が `null` の項目も省略しません)。
- チャネルメッセージは、投稿・返信の区別なく 1 件ずつ並べます (投稿に含まれる `replies` は取り除き、返信は `replyToId` で投稿とつながります)。

```json
{
  "source": "teams",
  "since": "2026-12-01T00:00:00Z",
  "teams": [
    {
      "teamId": "e01f82c1-...",
      "channels": [
        {
          "channelId": "19:776e78c2...@thread.tacv2",
          "displayName": "サンプル標準チャネル",
          "membershipType": "standard",
          "messages": [
            { "id": "1796359812587", "replyToId": null, "messageType": "message", "createdDateTime": "2026-12-04T04:50:12.587Z", "subject": "画像埋め込み", "body": { "contentType": "html", "content": "..." }, ... },
            { "id": "1796361547719", "replyToId": "1796359812587", "messageType": "message", "createdDateTime": "2026-12-04T05:19:07.719Z", ... }
          ]
        }
      ]
    }
  ],
  "chats": [
    {
      "chatId": "19:4375211c-..._4590ae36-...@unq.gbl.spaces",
      "chatType": "oneOnOne",
      "topic": null,
      "messages": [
        { "id": "1796609...", "messageType": "message", "createdDateTime": "2026-12-07T01:57:09.000Z", "lastModifiedDateTime": "2026-12-07T01:57:09.000Z", "deletedDateTime": null, "chatId": "19:...", "from": { "user": { ... } }, "body": { "contentType": "text", "content": "..." }, ... }
      ]
    }
  ]
}
```

## 中国版 (21Vianet) で使う場合

中国版 Microsoft 365 は、グローバル版とは別のクラウドで、エンドポイントが異なります。
`config.properties` の `cloud` で切り替えます (未指定時は `global`)。

| | `cloud=global` (既定) | `cloud=china` |
|---|---|---|
| 認証 (トークン発行) | `https://login.microsoftonline.com` | `https://login.chinacloudapi.cn` |
| Graph API | `https://graph.microsoft.com/v1.0` | `https://microsoftgraph.chinacloudapi.cn/v1.0` |
| スコープ | `https://graph.microsoft.com/.default` | `https://microsoftgraph.chinacloudapi.cn/.default` |

```properties
cloud=china
# client-certificate も可
auth.mode=client-secret
client.id=<中国版で登録したアプリのクライアントID>
tenant.id=<中国版のテナントID>
client.secret=<シークレットの値>
mail.user=user@contoso.partner.onmschina.cn
```

- テナント・アカウント・アプリ登録はグローバル版と **別物** です。アプリ登録は中国版の Azure ポータル (https://portal.azure.cn) で行い、グローバル版のクライアント ID は使えません。
- Exchange Online PowerShell は `Connect-ExchangeOnline -ExchangeEnvironmentName O365China` で接続します。
  - RBAC for Applications の設定コマンド (手順 3-B) は同じで、接続方法だけが異なります。ただし、中国版で RBAC for Applications が使えるかは要確認です。
- Graph API や Exchange の機能 (RBAC for Applications など) は、グローバル版と提供状況が異なる場合があります。利用前に中国版のドキュメントで確認してください。
  - たとえば、メールの差分取得 (`delta` クエリ) は中国版では使えません。
- グローバル版との差分の詳細と、実装上の留意点は [docs/global-vs-china-differences.md](docs/global-vs-china-differences.md) を参照してください。

## トラブルシューティング

認証エラー時は、ログの `WARN ... msal4j` 行に `AADSTSxxxxx` コードが出ます。

| エラー | 主な原因 |
|---|---|
| `AADSTS700016` / `AADSTS700038` | `client.id` の誤り、または `tenant.id` のテナントにアプリが存在しない |
| `AADSTS7000215` (Invalid client secret) | `client.secret` の誤り (シークレット ID を設定している、値のコピー漏れなど) |
| `AADSTS7000222` | クライアントシークレットの有効期限切れ。新しいシークレットを作成する |
| `AADSTS700027` | 証明書がアプリ登録にアップロードされていない、または別の証明書を使っている (`client.certificate.path` を確認) |
| `Failed to parse the certificate ... keystore password was incorrect` | `client.certificate.password` (PFX のパスワード) の誤り |
| Graph API エラー `403 ErrorAccessDenied` | アクセス権が無い (手順 3-A の管理者の同意が未実施、または 3-B のスコープ外のメールボックス) |
| `AADSTS530035` (`Connect-ExchangeOnline -Device` 時) | セキュリティの既定値群により、デバイスコード方式のサインインがブロックされている。PC のブラウザで通常の `Connect-ExchangeOnline` を使う |
| `New-ManagementScope`: `... you first need to run the command: Enable-OrganizationCustomization` | 組織のカスタマイズが未有効、または有効化の反映待ち。`Enable-OrganizationCustomization` を実行し、時間を置いて再実行する |
| Graph API エラー `MailboxNotEnabledForRESTAPI` など | `mail.user` に Exchange Online のメールボックスが無い (ライセンス未割り当て、作成直後で未反映) |
| Graph API エラー `400 ErrorInvalidIdMalformed` | `mail.message-id` の値が不正 |

## 補足・今後の拡張候補

- 取得件数は 1 回のリクエスト分 (最大 100) のみです。全件取得には `PageIterator` によるページングを追加します。
- 新着のみ取得したい場合は `delta` クエリや `$filter=receivedDateTime ge ...` が利用できます。
  - 中国版ではメールの `delta` クエリが使えないため、`$filter=receivedDateTime ge ...` による取得を使います。

## 付録: 委任アクセス (`/me`) でサインインしたユーザー自身のメールを取得する

アプリケーションアクセスの代わりに、ユーザーがブラウザでサインインし、**そのユーザー自身のメールボックス** を読む方式です
(デバイスコードフロー)。個人の Microsoft アカウント (outlook.com など) はこちらの方式のみ対応しています。

### 違い

| | アプリケーションアクセス (本編) | 委任アクセス (付録) |
|---|---|---|
| `auth.mode` | `client-secret` | `device-code` |
| サインイン | 不要 | **実行のたびに** ブラウザでサインインが必要 (トークンはメモリ上のみで保持) |
| 読めるメールボックス | `mail.user` で指定したメールボックス | サインインしたユーザー自身のみ |
| 呼び出す API | `/users/{mail.user}/...` | `/me/...` |
| 必要なアクセス許可 | Microsoft Graph の **アプリケーションの許可** `Mail.Read` (または RBAC for Applications) | Microsoft Graph の **委任されたアクセス許可** `User.Read` / `Mail.Read` |

取得内容の設定 (`mail.*`) と出力形式は本編と同じです。

### アプリ登録の追加設定

本編の手順 1 のアプリ登録に、次を設定します。クライアントシークレットは不要です。

1. **認証** (Authentication) → 設定 → **パブリック クライアント フローを許可する** を有効にして保存 (デバイスコードフローに必須)
2. **API のアクセス許可** → Microsoft Graph → **委任されたアクセス許可** で `User.Read` (既定で追加済み) と `Mail.Read` を追加
   - テナントの「ユーザーの同意」設定によっては、管理者の同意が必要です。
3. 個人の Microsoft アカウントで使う場合のみ: **サポートされているアカウントの種類** を
   「**任意の組織ディレクトリ内のアカウントと個人用 Microsoft アカウント**」にする
   - `Property api.requestedAccessTokenVersion is invalid` で保存できない場合は、先に **マニフェスト** の
     `"requestedAccessTokenVersion": null` を `2` に変えて保存してから変更します。

### 設定ファイル

```properties
auth.mode=device-code
client.id=<クライアントID>
# 企業アカウント: テナント ID (または organizations) / 個人の Microsoft アカウント: consumers
tenant.id=<テナントID>
```

`client.secret` と `mail.user` は使いません。中国版 (`cloud=china`) では `consumers` は使えません。

### 実行

実行すると標準エラー出力に次のように表示されるので、ブラウザで URL を開いてコードを入力し、サインイン・同意します。

```
To sign in, use a web browser to open the page https://www.microsoft.com/link and enter the code XXXXXXXX to authenticate.
```

### よくあるエラー

| エラー | 主な原因 |
|---|---|
| `AADSTS7000218` | 「パブリック クライアント フローを許可する」が無効のまま |
| `AADSTS700016` (`tenant.id=consumers` 時) | アプリが個人アカウント非対応 (アカウントの種類が「この組織ディレクトリのみ」) |
| `AADSTS50020` など (アカウントがテナントに存在しない) | サインインしたアカウントが `tenant.id` のテナントに属していない (個人アカウントは `consumers`) |
| `AADSTS65001` | 同意が未実施。企業テナントでは管理者の同意が必要な場合あり |
