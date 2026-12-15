# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## 概要

Microsoft Graph API でメールと Teams のメッセージ (チャネル・チャット) を取得する、ローカル実行用の Java CLI サンプル。
Microsoft Graph Java SDK v6 と Azure Identity を使用し、HTTP やトークン処理は自前で書かない。
コメント・ユーザー向けメッセージ・README はすべて日本語。

## コマンド

```bash
mvn -q compile                                              # ビルド (Java 17 / maven.compiler.release=17)
mvn -q compile exec:java                                    # 実行 (./config.properties の source と mail.* / teams.* に従い取得)
mvn -q compile exec:java -Dexec.args="--config other.properties"   # 別の設定ファイル
```

- テスト・Lint は未整備 (`src/test` なし、プラグインなし)。検証は実行して確認する。
- Javadoc の確認: `mvn -B javadoc:javadoc -Dshow=public -DadditionalOptions=-Xdoclint:all` で警告が出ないこと (生成物 `target/reports` はコミット対象外)。
- 実行にはカレントディレクトリの `config.properties` が必要 (`config.properties.example` をコピー。`.gitignore` 済みで、クライアントシークレット等を含むためコミットしない)。別ファイルは `--config PATH` (引数はこれのみ。取得対象は `source`、取得内容は取得対象ごとの `mail.*` / `teams.*` で指定する)。
- `exec:java` の出力をパイプで受けると表示が遅れることがある。その場合は Java で直接起動する:
  `mvn -q dependency:build-classpath -Dmdep.outputFile=cp.txt && java -cp target/classes:$(cat cp.txt) com.example.graphsample.App`
- ログは slf4j-simple、既定レベル warn (`src/main/resources/simplelogger.properties`)。認証失敗時の `ClientAuthenticationException` には原因が載らず、`AADSTS` エラーコードは msal4j の WARN ログ行にだけ出る。

## アーキテクチャ

パッケージ (`com.example.graphsample` の下): `config` (設定) / `graph` (Graph の接続・呼び出しの共通処理) / `mail` / `teams` (メッセージ取得) / `teams.files` (本文の画像・添付ファイル) / `storage` (保存先)。`App` だけ直下に置く。
依存は `App` → `mail` / `teams` / `teams.files` → `graph` / `storage` / `config` の向きにする (下位のパッケージから `App` や上位を参照しない。`config` の `AppConfig` が `mail.MailSearchCriteria` を作るため、`config` と `mail` だけは相互に参照している)。
クラス名には取得元を付ける (`TeamsChannelService` など。将来ほかの会話データの取得元を足しても区別できるように)。各パッケージの説明は `package-info.java` に書く。

処理の流れ: `App` → `AppConfig.load` (設定読込・検証。メールでは `mail.*` の検索条件を `MailSearchCriteria` に変換) → `GraphClientFactory.create` → `source` に応じて `MailService`、または `TeamsChannelService` / `TeamsChatService` (Teams は指定したものだけ) で取得。

設定は3つの直交する軸 (認証モード・接続先クラウド・取得対象) で決まり、いずれも `AppConfig` 内の enum で定義している。
`AppConfig` は `cloud` / `authMode` / `credentials` (`Credentials`: アプリ登録と資格情報) / `source` と、取得対象ごとの設定 (`mail`: `MailSettings`、`teams`: `TeamsSettings`) で構成する。取得対象ごとの設定は、`source` に応じてどちらか一方だけが入る (もう一方は null)。
`GraphJsonClient` は `App` で 1 つ作り、各サービスに渡す (サービスの中では作らない)。

**認証モード `auth.mode` (`AppConfig.AuthMode`)**

| モード | 認証 | 呼ぶ API |
|---|---|---|
| `device-code` | 委任 (`DeviceCodeCredential`) | `/me/...` |
| `client-secret` | アプリケーション (`ClientSecretCredential`) | `/users/{mail.user}/...` |
| `client-certificate` | アプリケーション (`ClientCertificateCredential`。PEM / PFX は拡張子で `CertificateFormat` が判定) | `/users/{mail.user}/...` |

- 個人 Microsoft アカウントは委任のみ対応 (`tenant.id=consumers`)。アプリケーションアクセス (`AuthMode.isApplication()` が true のモード) では `consumers`/`common`/`organizations` を起動時に拒否する。
- モードを追加する場合、`AppConfig.loadCredentials`・`GraphClientFactory.create`・`MailService.create` の `switch` 式 (default なし) を更新する。漏れるとコンパイルエラーになる。
- SDK 6.x では `client.me()` も `client.users().byUserId(id)` も `UserItemRequestBuilder` を返す。`MailService` はこれを利用し、取得処理を共通化している。モードによって変わるのは、対象メールボックスとその表示名の取り方だけ。

**接続先クラウド `cloud` (`AppConfig.Cloud`、既定 `global`)**

クラウドごとに次の3点を切り替えている (`GraphClientFactory`)。新しいクラウドを足すときも同じ3点が必要。
1. Azure Identity の `authorityHost` (`login.microsoftonline.com` / `login.chinacloudapi.cn`)
2. Graph のベース URL: `getRequestAdapter().setBaseUrl(graphEndpoint + "/v1.0")` (SDK 既定はグローバル固定)
3. スコープ: 委任は `"<graphEndpoint>/Mail.Read"` のように完全修飾、アプリは `"<graphEndpoint>/.default"`。`Mail.Read` のような短縮形はグローバル版 Graph と解釈されるため使わない。

- Graph SDK は許可ホスト (`graph.microsoft.com`、`microsoftgraph.chinacloudapi.cn`、米国政府版など) にしか `Authorization` ヘッダーを付けない。一覧にないホストを使う場合は、`AzureIdentityAuthenticationProvider` に allowedHosts を渡して構築する必要がある。
- `cloud=china` と `tenant.id=consumers` の組み合わせは拒否する (中国版に個人アカウントはない)。

**取得対象 `source` (`AppConfig.Source`、既定 `mail`)**

設定キーは取得対象ごとの名前空間 (`mail.*` / `teams.*`) に分かれる。

| 取得対象 | 設定 | 処理 |
|---|---|---|
| `mail` | `mail.user` (委任アクセスでは使わず `/me`)、検索条件 `mail.folder` / `mail.days` / `mail.since` / `mail.until` / `mail.order` / `mail.top` / `mail.message-id` | `MailService` |
| `teams` | `teams.channel.team-ids` (チャネルを取得するチーム ID)、`teams.chat.users` (チャットを取得するユーザー ID / UPN)、基準日時 `teams.since` / `teams.days`、本文の画像・添付ファイルの取得 `teams.{channel,chat}.download-{images,attachments}` と保存先 `teams.download-dir` (任意) | `TeamsChannelService` / `TeamsChatService` / `TeamsImageDownloader` / `TeamsAttachmentDownloader` (+ `FileStorage`) |

- Teams は、`teams.channel.team-ids` と `teams.chat.users` のうち指定したものだけを取得する (少なくとも一方は必須。`TeamsSettings.fetchesChannels()` / `fetchesChats()`)。結果は `App.fetchTeams` で 1 つの JSON にまとめる。
- Teams はアプリケーションアクセスのみ対応 (`device-code` との組み合わせは `AppConfig.load` で拒否する)。
- 取得対象を追加する場合、`AppConfig.load` と `App.main` の `switch` 式 (default なし) を両方更新する。
- Teams の出力は `{"source": "teams", "since", "teams": [...], "chats": [...]}`。指定しなかった方のキーは出さない。出力のキーは `TeamsJson` の定数を使う (組み立てる側と読む側で文字列を直書きしない)。
- 本文の画像・添付ファイルは、チャネル・チャットそれぞれの設定 (`AppConfig.FileDownloads`) が true のものだけを `App.fetchTeams` が取得直後に保存し、各チャネル・チャットに `images` / `attachments` を追加する (メッセージ自体は加工しない)。保存先は `FileStorage` (キー = 保存先の中での相対パス。データは `InputStream` で受け取る) で抽象化しており、現在の実装はローカルの `LocalFileStorage` だけ (将来オブジェクトストレージの実装を足す想定)。ダウンロードは `GraphJsonClient.download(request, handler)` でストリームのまま保存先に渡す (メモリに全部読まない)。キーの組み立て (`/` でつなぐ・ID やファイル名を使える文字にする) は `StorageKeys` にまとめている。
  - `TeamsImageDownloader`: 本文の `<img src=".../hostedContents/{id}/$value">` を取得。キーは `channels/{チーム}/{チャネル}/{メッセージ ID}-{連番}{拡張子}` / `chats/{チャット}/...`。1 件ごとの取得は `FileDownloadResult.attempt` で行う (添付ファイルと共通)。
  - `TeamsAttachmentDownloader`: `contentType` が `reference` の添付について、`contentUrl` → 共有 ID → `GET /shares/{id}/driveItem` → `GET /drives/{driveId}/items/{itemId}/content`。キーは `attachments/{driveId}/{itemId}/{ファイル名}` で、1 インスタンス内で同じファイルは再取得しない。100 MB 超 (`MAX_SIZE`) はスキップ。SharePoint 以外のホストは呼ばずに `unsupported`、ドライブのアイテムに `file` が無い (フォルダーなど)・`driveId` / `id` / `size` が無い場合も `unsupported` (項目があるものとして取り出さない)。`Files.Read.All` が必要。
  - 取得結果の `status` は `saved` / `skipped` (`reason`) / `failed` (`error`)。`FileDownloadResult.attempt` が例外を分類する: 403 は `inaccessible` (共有 ID で解決できないと、権限なしもファイルなしも 403)、404 は `not-found`、400 は `unsupported` でスキップ。それ以外の Graph のエラー (`ApiException`。500 など)・通信エラー (SDK は原因が `IOException` の `RuntimeException` で投げる)・ダウンロード中の読み込みの失敗 (`UncheckedIOException`) は `failed` として記録して続ける。保存先の書き込みの失敗 (`FileStorageException`) とそれ以外の例外は投げて全体を止める。メッセージの取得 (チャネル・チャット) は対象外 (エラーで止める)。
  - `FileStorage.save` は「すべて成功するか、何も残さない」。`LocalFileStorage` は同じフォルダーの一時ファイル (`.tmp-*.part`) に書いてから `ATOMIC_MOVE` で置き換え、失敗時は一時ファイルを消す。`data` の読み込みの失敗は `UncheckedIOException`、書き込みの失敗は `FileStorageException` に分ける。
  - ファイル名の日本語はそのまま使うため、`sun.jnu.encoding` が UTF-8 でない環境 (`LANG` 未設定の Linux など) では `LocalFileStorage` がパスを作れない (`IllegalStateException` で案内する)。

**メール取得と出力 (`MailService` / `App`)**

- 出力は Graph の応答 JSON をそのまま Gson で整形したもの (`serializeNulls` で値が null の項目も出す)。SDK のモデルには変換せず、SDK でリクエストを組み立てて (`toGetRequestInformation`)、`GraphJsonClient` (`RequestAdapter.sendPrimitive(..., InputStream.class)`) で生の応答を受け取る。エラー応答は `GraphJsonClient` の `ERROR_MAPPING` で `ODataError` 例外に変換している。
- 標準出力は JSON 専用。メールボックス名・絞り込み条件・デバイスコードの案内は標準エラー出力に出す (`System.out` に補足情報を足さない)。
- 一覧は `LIST_SELECT` で `$select` を絞っている。個別取得は `$select` なし (全プロパティ)。本文は `Prefer: outlook.body-content-type="text"` でテキスト形式。
- 一覧の検索条件は `MailSearchCriteria` (ビルダー) に集約し、`$filter` / `$orderby` / `$top` とフォルダーへの変換もここで行う。設定ファイルの `mail.*` の検索条件は `AppConfig.loadSearchCriteria()` で変換するだけ。条件を増やすときは `MailSearchCriteria` に追加し、対応する `mail.*` キーを足す。`mail.message-id` を指定すると一覧ではなく個別取得になる。
- メールの日時は `receivedDateTime` に統一している (受信メールは受信日時、送信済みメールは送信日時が入る。Graph に受信・送信をまとめた専用の日時プロパティはない)。
- `$filter` と `$orderby` を併用するときは、`$orderby` のプロパティが `$filter` にも含まれていないと Graph が `400 InefficientFilter` を返す。並び順を別プロパティにする場合は注意。
- 一覧は1リクエスト (最大100件) のみ。ページングとトークンの永続キャッシュは未実装 (実行ごとにサインインが必要)。

**Teams のチャネルメッセージ取得 (`TeamsChannelService`)**

- 処理の考え方は `docs/teams-message-retrieval-design.md`。中国版と共通の API (一覧をたどるもの) だけを使い、一括エクスポート・delta・変更通知は使わない。
- 投稿の一覧 (`$top=50&$expand=replies`) は、スレッド内の投稿・返信の `createdDateTime` の最大値の新しい順に返る (公式ドキュメントの説明とは異なり、検証で確認)。この値が基準日時より前のスレッドが出たら取得をやめる。止める条件に `lastModifiedDateTime` を使わない (編集・リアクションで更新されるが並び順は変わらない)。
- 出力 (`teams` キーの値) は、チーム → チャネル → メッセージの階層の配列 `[{"teamId", "channels": [{"channelId", "displayName", "membershipType", "messages": [...]}]}]`。チャネルの一覧は標準・プライベート・共有をすべて含み、読めないチャネルはスキップする。`messages` は Graph のメッセージをそのまま入れ、投稿・返信を平坦に並べる (投稿の `replies` は取り除く)。基準日時以降に作成され、削除されていないものだけを出す。編集・削除・リアクションの変化は拾わない。
- すべての API に `Prefer: include-unknown-enum-members` を付ける (付けないとシステムメッセージが `unknownFutureValue` になる)。
- ページングは `GraphJsonClient.listAll` / `forEachPage` (途中でやめる場合) で行う。1 ページ目のリクエストだけを渡せばよく、次のページは `@odata.nextLink` の URL を GET し、1 ページ目のヘッダー (`Prefer` など) を引き継ぐ。返信が 200 件を超える投稿は `replies@odata.nextLink` で続きを取る。
- 403 / 404 (権限のないチャネル・存在しないチーム) はスキップして標準エラー出力に表示し、処理を続ける (`GraphJsonClient.skipIfForbiddenOrNotFound` で呼ぶと、スキップ時は表示して `Optional.empty()` を返す)。Prefer ヘッダーの付与・JSON の値の取り出し・スキップするエラーの判定 (`isForbiddenOrNotFound`)・スキップの表示 (`warnSkipped`。書式は `スキップ: {対象} ({理由})`) は、Teams に限らない Graph 共通の処理として `GraphJsonClient` の static メソッドにまとめている。

**Teams のチャットメッセージ取得 (`TeamsChatService`)**

- 対象ユーザーごとにチャットの一覧 (`/users/{id}/chats`) を取り、チャット ID で重複を除いてから、チャットごとにメッセージを取得する。
- メッセージは `$orderby=lastModifiedDateTime desc&$filter=lastModifiedDateTime gt {基準日時}` で API 側で絞り込む (`$orderby` と `$filter` は同じプロパティにする。`createdDateTime` は `gt` を使えない)。チャネルと異なり、既存のメッセージの編集・削除・リアクションも返る。削除済みも除外せず出力する。
- 出力 (`chats` キーの値) は `[{"chatId", "chatType", "topic", "messages": [...]}]`。
- 他テナントのチャット (`tenantId` が `tenant.id` と異なる) は除外する (`tenant.id` が GUID の場合のみ判定)。403 / 404 はスキップして標準エラー出力に表示する。

## 注意点

- クラス・public メソッドには日本語の Javadoc を書く (概要に加え、`@param` / `@return` / 主な `@throws`)。

- 資格情報は `AppConfig.Credentials` にまとめ、`toString()` でクライアントシークレット・証明書のパスワードを伏せている。`Credentials` に秘密の値を足す場合は `toString()` も更新する。
- 設定キーを追加・変更したら、README の設定表・設定例と `config.properties.example` も更新する。
- README の手順はアプリケーションアクセス (`client-secret` / `client-certificate`) 前提で、アプリ登録・資格情報 (シークレット / 証明書) の作成・アクセス権の付与 (Entra ID の許可 / Exchange Online RBAC for Applications)・中国版の注意点・AADSTS エラーの対処表がある。`device-code` (`/me`) は README 末尾の付録で補足的に扱う (本編を `device-code` 主体の書き方に戻さない)。

## 資料 (`docs/`) の作成・更新

- `docs/` の資料・用語集を作成・更新するときは、書き始める前に必ず `docs/writing-guide.md` を読み、その手順とルールに従う。
- 特に: 目的・読み手・前提を先に確認する / 目次を合意してから本文を書く / Microsoft Learn の公式ドキュメントで確認し、確認できないことは「未確認事項」に入れる / 書き終えたら重複を削って推敲する。
- 用語は公式の言葉 (Microsoft Learn の日本語版・管理画面の表記) に揃える。言葉を対比させるとき・表にまとめるときは、同じレイヤの概念どうしか確認する (表の行ごとに違う観点を書かない)。
- 新しい用語は `docs/glossary.md` に追加する。
