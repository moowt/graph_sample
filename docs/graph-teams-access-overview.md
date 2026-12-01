# Microsoft Graph による Teams データ取得: 全体像・権限・取得方法の概要

Graph API で Teams のデータ (チーム・チャネル・チャット・メッセージなど) を取得する際の、データの構造、権限、テナント側でアクセス対象を絞る方法、主な API を整理する。
2026 年 12 月時点の Microsoft の公開情報に基づくため、導入前に公式ドキュメントで最新の仕様を確認すること。
本サンプルは Teams の取得に未対応 (検討段階)。

認証方式 (委任 / アプリケーション、資格情報、接続先クラウド) はメールと共通のため、[メール取得の概要](graph-mail-access-overview.md) の 2 章を参照。

---

## 1. Teams のデータ構造

### 1.1 全体像

Teams のデータは大きく次の 3 つに分かれる。

| 種類 | 概要 | メールで例えると |
|---|---|---|
| **チャネルの投稿** | チームの中のチャネル (「一般」など) への投稿 | 部署の共有掲示板 |
| **チャット** | 1 対 1・グループ・会議のチャット | 個人のメールボックス |
| **会議** | オンライン会議のトランスクリプト (文字起こし)・録画など | (該当なし) |

```
テナント
├─ チーム「営業部」 (= Microsoft 365 グループ)
│   ├─ チャネル「一般」 (standard)
│   │   └─ 投稿 ─ 返信
│   ├─ チャネル「案件A」 (standard)
│   ├─ チャネル「管理職」 (private)
│   └─ チャネル「他社と共同」 (shared)
├─ チーム「開発部」
│
├─ ユーザー A
│   ├─ チャット (1 対 1 / グループ / 会議) ─ メッセージ
│   ├─ オンライン会議 ─ トランスクリプト / 録画
│   └─ プレゼンス (在席状態)
└─ ユーザー B
```

- **チャネルとチャットは別物**。チャネルはチームに属し、チャットはチームと無関係にユーザー同士で作られる。API も別系統になる。

### 1.2 Teams は複数のサービスの組み合わせ

Teams は、既存の Microsoft 365 のサービスを 1 つの画面にまとめたもので、データは裏側の各サービスに分かれて保存されている。

| データ | 保存先 | Graph での扱い |
|---|---|---|
| チームのメンバー | Microsoft 365 グループ | チームの ID はグループの ID と同じ |
| メッセージ本文・本文に貼った画像 | Teams のチャットサービス | Teams の API (`/teams/...`、`/chats/...`) |
| チャネルの添付ファイル | SharePoint (チームのサイト) | ドライブの API (`/drives/...`) |
| チャットの添付ファイル | 送信者の OneDrive | ドライブの API (`/drives/...`) |
| 会議の予定 | Exchange (予定表) | 予定表の API (`/users/{id}/events`) |

Graph API は、この裏側の区切りをほぼそのまま見せる。そのため、「メッセージ」「画像」「添付ファイル」は別々の API で取得する (1.7 を参照)。

### 1.3 チーム

- チームは、Microsoft 365 グループに Teams の機能を付けたもの。チームの ID は、対応するグループの ID と同じ。
- チームを作ると、ファイル保存用の SharePoint サイトも作られる。

### 1.4 チャネル

1 つのチームの中に複数のチャネルがある。チャネルには、見られる人の範囲で 3 種類ある (`membershipType`)。

| 種類 | 呼び名 | 見られる人 | ファイルの保存先 |
|---|---|---|---|
| `standard` | 標準チャネル | チームのメンバー全員 | チームの SharePoint サイト (チャネルごとのフォルダー) |
| `private` | プライベートチャネル (鍵付き) | チーム内で、そのチャネルに招待された人だけ | チャネル専用の SharePoint サイト |
| `shared` | 共有チャネル | チームに関係なく招待された人 (他テナントの人も可) | チャネル専用の SharePoint サイト |

- チームを作ると「一般」チャネル (標準) が必ず作られる。
- 委任アクセスでは、自分がメンバーでないプライベートチャネル・共有チャネルは一覧に出てこない。
- 共有チャネルは、アプリケーションアクセスでは **チャネルの持ち主のテナントからしか取得できない** (5.7 を参照)。
- `shared` は、`Prefer: include-unknown-enum-members` ヘッダーを付けないと `unknownFutureValue` という値で返る (5.6 を参照)。

チャネルには、表示形式も 2 種類ある (`layoutType`)。

| 値 | 表示形式 |
|---|---|
| `post` (既定) | 従来の「投稿 + 返信」の掲示板型 |
| `chat` | グループチャットのように時系列で流れる形。特定の話題についてはスレッドも作れる |

- `chat` レイアウトのチャネルで、API の返り方 (返信の扱いなど) が変わるかどうかは、公式ドキュメントでは確認できなかった (7 章を参照)。

### 1.5 チャット

チャットには 3 種類ある (`chatType`)。どれも同じ API で取得でき、種類はプロパティとして返る。

| 種類 | 概要 |
|---|---|
| `oneOnOne` | 1 対 1 のチャット。メンバーは固定で、追加・削除できない |
| `group` | グループチャット。後からメンバーを追加・削除できる |
| `meeting` | オンライン会議に付随するチャット。会議を作ると自動で作られる |

### 1.6 メッセージとスレッド

チャネルとチャットで、メッセージのまとまり方が異なる。

**チャネル (`post` レイアウト): 「投稿」と「返信」の 2 段構造**

```
チャネル「案件A」
 ├─ 投稿「来週の打ち合わせについて」   ← ルートメッセージ (件名 subject を付けられる)
 │    ├─ 返信「火曜でどうですか」       ← replyToId = 投稿の ID
 │    └─ 返信「OKです」
 └─ 投稿「資料を共有します」
      └─ 返信「ありがとうございます」
```

- 「投稿 + その返信」のまとまりを **スレッド** と呼ぶ。階層は 2 段までで、返信への返信はない。
- メッセージ一覧の API (`.../messages`) が返すのは **投稿だけ**。返信は別の API (`.../messages/{id}/replies`) で取得するか、`$expand=replies` で投稿と一緒に取得する。

**チャット: 時系列に並ぶだけ**

```
チャット「山田さん」
  10:00 山田「お疲れさまです」
  10:01 自分「お疲れさまです！」
  10:05 山田「(引用) 例の件ですが…」
```

- スレッドはない。`replyToId` はチャネルの返信にだけ入り、チャットでは使われない。
- チャットの「返信」機能は、元のメッセージを引用して新しいメッセージを送るもので、親子関係にはならない。

**メッセージの主なプロパティ** (チャネル・チャット共通。型は `chatMessage`)

| プロパティ | 内容 |
|---|---|
| `messageType` | `message` (通常の発言) / `systemEventMessage` (「〇〇さんが参加しました」などのシステム通知) など |
| `from` | 送信者 (ユーザー、またはボットなどのアプリ) |
| `body` | 本文。`contentType` が `text` または `html`。**メンションを含むメッセージは必ず HTML** |
| `subject` | 件名 (チャネルの投稿のみ) |
| `createdDateTime` / `lastModifiedDateTime` / `lastEditedDateTime` | 作成日時 / 最終更新日時 / 編集日時 |
| `deletedDateTime` | 削除された日時 (削除済みメッセージは本文が空になる) |
| `replyToId` | 親の投稿の ID (チャネルの返信のみ) |
| `mentions` / `reactions` | メンション / リアクション |
| `attachments` | 添付ファイルへの参照、転送されたメッセージ (`forwardedMessageReference`) など |

- メールの `Prefer: outlook.body-content-type="text"` に相当する、本文をテキストに変換する指定はない。

### 1.7 画像・ファイル

画像の保存先は、「本文に貼ったか」「ファイルとして添付したか」で決まる。

| 送り方 | 保存先 | Graph での扱い |
|---|---|---|
| 本文に直接貼る (スクリーンショットの貼り付けなど) | **メッセージと一体** (チャネル・チャットとも同じ) | `hostedContents`。本文の HTML に `<img src="https://graph.microsoft.com/.../hostedContents/{id}/$value">` の形で参照が入る |
| ファイルとして添付 (チャネル) | チームの SharePoint サイト | `attachments` にファイルへのリンク (`contentType: reference`) が入る。中身はドライブの API で取得する |
| ファイルとして添付 (チャット) | 送信者の OneDrive (「Microsoft Teams Chat Files」フォルダー)。チャットの参加者に共有される | 同上 |

```
メッセージ
 ├─ 本文 (HTML)  …「この画面を見てください <img src=画像1> 」
 ├─ hostedContents … 画像1 の実体             ← メッセージと一体
 └─ attachments  … 「資料.xlsx」へのリンク     ← 実体は SharePoint / OneDrive
```

- `hostedContents` は、メッセージを読む権限で取得できる。添付ファイルの中身を取るには、ファイル用の権限 (`Files.Read.All` など) が別に必要。
- チャットのメッセージを削除しても、OneDrive のファイルは残る (メッセージからの参照が消えるだけ)。
- 送信者が退職して OneDrive が削除されると、チャットの添付ファイルも見られなくなる可能性がある。

**OneDrive と SharePoint の違い**: OneDrive は個人用、SharePoint はチーム用の保存場所。会社・学校の OneDrive (OneDrive for Business) の中身は「各ユーザー専用の SharePoint サイト」で、Graph ではどちらも同じドライブの API で扱える (`/users/{id}/drive`、`/groups/{id}/drive`、`/sites/{id}/drive`)。

### 1.8 メールとの比較

| | メール | チャネル | チャット |
|---|---|---|---|
| まとまりの単位 | メールボックス → フォルダー | チーム → チャネル | チャット |
| 対象の指定方法 | ユーザー (`/users/{id}/messages`) | **場所** (`/teams/{id}/channels/{id}/messages`) | ユーザー (`/users/{id}/chats`) またはチャット ID |
| スレッド | `conversationId` で緩くまとまる | 投稿と返信の **明確な親子関係** | なし (時系列のみ) |
| 一覧で返るもの | メール全件 | **投稿だけ** (返信は別に取る) | メッセージ全件 |
| 本文 | テキスト / HTML を指定できる | テキスト / HTML (指定不可) | 同左 |
| 添付ファイル | メールの中にある | SharePoint へのリンク | OneDrive へのリンク |

---

## 2. 認証方式での Teams 特有の注意点

認証方式そのものはメールと同じ ([メール取得の概要](graph-mail-access-overview.md) の 2 章)。Teams では次の点が異なる。

| 項目 | 内容 |
|---|---|
| 個人の Microsoft アカウント | Teams の API は **委任アクセスでも非対応** (メールと違い、`tenant.id=consumers` は使えない) |
| 委任アクセスで読める範囲 | サインインしたユーザーが Teams の画面で見られる範囲 (参加しているチーム・チャネル・チャット) |
| 委任アクセスでの管理者の同意 | チャネルのメッセージ (`ChannelMessage.Read.All`) は **委任でも管理者の同意が必要**。チャット (`Chat.Read`) はユーザーの同意でよい |
| アプリケーションアクセスで読める範囲 | テナント内の全チーム・全チャット (4 章で絞り方を説明) |
| キーワード検索 | Microsoft Search API (`/search/query`) で Teams のメッセージを検索できるが、対象は **サインインしたユーザーのメッセージだけ** (バッチ処理には使えない) |

バッチ処理でテナント全体のデータを取得する用途には、アプリケーションアクセスを使う。

---

## 3. Teams 関連の権限

### 3.1 主な権限

| 権限 | できること | 備考 |
|---|---|---|
| `Team.ReadBasic.All` | チームの一覧・名前・説明を読む | |
| `Channel.ReadBasic.All` | チャネルの一覧・名前・説明を読む | |
| `TeamMember.Read.All` / `ChannelMember.Read.All` | チーム / チャネルのメンバーを読む | |
| `ChannelMessage.Read.All` | チャネルのメッセージ (投稿・返信・本文の画像) を読む | |
| `Chat.ReadBasic` 系 | チャットの一覧・名前・メンバーを読む。**メッセージは読めない** | |
| `Chat.Read` 系 | チャットのメッセージ (本文の画像を含む) を読む | 委任は `Chat.Read`、アプリは `Chat.Read.All` |
| `OnlineMeetingTranscript.Read.All` | 会議のトランスクリプトを読む | アプリでは別途 Application Access Policy が必要 (4.3 を参照) |
| `OnlineMeetingRecording.Read.All` | 会議の録画を読む | 同上 |
| `Presence.Read.All` | プレゼンス (在席状態) を読む | |
| `CallRecords.Read.All` | 通話記録を読む | アプリケーション専用 |
| `Files.Read.All` | 添付ファイルの中身 (SharePoint / OneDrive) を読む | Teams の権限ではないが、添付ファイルの取得に必要 |

### 3.2 委任とアプリケーションでの提供状況

| 権限 | 委任 | アプリケーション | 管理者の同意 (委任 / アプリ) |
|---|---|---|---|
| `Team.ReadBasic.All` | ○ 参加しているチーム | ○ 全チーム | 不要 / 必要 |
| `Channel.ReadBasic.All` | ○ 見られるチャネル | ○ 全チャネル | 不要 / 必要 |
| `ChannelMessage.Read.All` | ○ 見られるチャネル | ○ 全チャネル | **必要** / 必要 |
| `Chat.ReadBasic` / `Chat.ReadBasic.All` | ○ 自分のチャット (`Chat.ReadBasic`) | ○ 全チャット (`Chat.ReadBasic.All`) | 不要 / 必要 |
| `Chat.Read` / `Chat.Read.All` | ○ 自分のチャット (`Chat.Read`) | ○ 全チャット (`Chat.Read.All`) | 不要 / 必要 |
| `OnlineMeetingTranscript.Read.All` | ○ | ○ (+ Application Access Policy) | 必要 / 必要 |

- 一括エクスポート (`getAllMessages`) と差分取得 (`delta`) は **アプリケーション専用**。
- 委任では `/me/...`、アプリケーションでは `/users/{id}/...` を使う点はメールと同じ。ただしチャネルは `/teams/{id}/channels/{id}/...` で、委任とアプリケーションで同じパスになる。

### 3.3 リソース固有の同意 (RSC)

テナント全体ではなく、**特定のチーム・チャット・会議だけ** を対象にする権限の仕組み。

| | 通常の権限 (例: `ChannelMessage.Read.All`) | RSC (例: `ChannelMessage.Read.Group`) |
|---|---|---|
| 対象 | テナント内の全チーム | アプリをインストールしたチームだけ |
| 権限の宣言 | Entra ID のアプリ登録 | Teams アプリのマニフェスト |
| 同意する人 | 管理者 | チーム・チャットのメンバー (管理者・所有者のポリシーで制限可) |
| 必要な準備 | アプリ登録のみ | Teams アプリを作成し、対象のチーム・チャットにインストールする |

主な RSC の権限:

| 権限 | 対象 |
|---|---|
| `ChannelMessage.Read.Group` | インストールしたチームの全チャネルのメッセージ |
| `ChatMessage.Read.Chat` | インストールしたチャットのメッセージ |
| `OnlineMeetingTranscript.Read.Chat` | インストールしたチャットに関連する会議のトランスクリプト (チャネル会議は対象外) |

- RSC の権限は Entra 管理センターには表示されない。Teams のアプリ情報の画面で確認する。
- チャネル単位の RSC 権限はない。チーム内の特定のチャネルだけに絞る場合は、アプリ側で制御する。

### 3.4 申請・課金・ライセンス

| 項目 | 現在の状況 |
|---|---|
| Microsoft への利用申請 | **不要**。かつてはアプリケーションアクセスでメッセージを読む API (Protected API) に申請と承認が必要だったが、2023 年 5 月 18 日に廃止された。現在は、アプリケーションの許可と管理者の同意があれば呼び出せる |
| 従量課金 | **なし**。一括エクスポートの API などは従量課金 (Metered API) だったが、2025 年 8 月 25 日に廃止された。課金の設定 (Azure サブスクリプションの紐付け) も不要 |
| ライセンス | 取得対象のユーザーに **Teams のライセンス** が割り当てられている必要がある |

- 古い記事や Q&A には、申請や課金が必要とする記述が残っているため注意する。

### 3.5 権限の選び方 (読み取り用途)

| 必要なもの | 選ぶ権限 (アプリケーション) |
|---|---|
| チーム・チャネルの一覧だけ | `Team.ReadBasic.All`、`Channel.ReadBasic.All` |
| チャネルのメッセージ | `ChannelMessage.Read.All` (特定のチームだけなら RSC の `ChannelMessage.Read.Group`) |
| チャットの一覧・メンバーだけ | `Chat.ReadBasic.All` |
| チャットのメッセージ | `Chat.Read.All` (特定のチャットだけなら RSC の `ChatMessage.Read.Chat`) |
| 添付ファイルの中身も | 上記 + `Files.Read.All` |
| 会議のトランスクリプト | `OnlineMeetingTranscript.Read.All` + Application Access Policy |

---

## 4. テナント側でアクセス対象を絞る設定

### 4.1 メールとの違い

メールでは、Exchange Online RBAC for Applications で、アプリが読めるメールボックスを絞れる。
Teams のチャット・チャネルには、**これに相当する「テナント全体の権限を、特定のユーザー・チームに絞る」仕組みは見当たらない**。

| 対象 | 絞る方法 | 絞れる単位 |
|---|---|---|
| チャネルのメッセージ | RSC (`ChannelMessage.Read.Group`) | アプリをインストールしたチーム |
| チャットのメッセージ | RSC (`ChatMessage.Read.Chat`) | アプリをインストールしたチャット |
| 会議 (トランスクリプト・録画など) | Application Access Policy | ユーザー (会議の開催者) |

- `Chat.Read.All` / `ChannelMessage.Read.All` (アプリケーション) は、付与するとテナント内の全チャット / 全チャネルが対象になる。
- Exchange Online RBAC for Applications は Exchange のデータ (メール・予定表など) だけが対象で、Teams には効かない。
- 会議用の Application Access Policy は、チャット・チャネルのメッセージには効かない。

### 4.2 RSC で絞る

- 対象のチーム・チャットに、RSC の権限を宣言した Teams アプリをインストールする (3.3 を参照)。
- Entra ID 側で `Chat.Read.All` などのテナント全体の権限を付与していると全体が読めてしまうため、RSC で絞る場合はテナント全体の権限を付与しない。
- 「特定のユーザーが参加しているチャットすべて」のように、条件で自動的に対象を決めることはできない。チャットごとにアプリのインストールが必要。
- Teams アプリの作成 (マニフェスト) とインストールが必要なため、CLI のサンプルとしては準備が大がかりになる。

### 4.3 オンライン会議の Application Access Policy

アプリケーションアクセスで会議のデータ (トランスクリプト・録画など) を取得するには、Teams 管理者がポリシーを作成し、対象ユーザーに割り当てる必要がある。

- 対象は会議の開催者 (リクエストのパスで指定するユーザー)。
- 設定は PowerShell で行う (`New-CsApplicationAccessPolicy`、`Grant-CsApplicationAccessPolicy`)。公式手順では Skype for Business PowerShell への接続と記載されている (現在は Microsoft Teams PowerShell モジュールに統合)。
- メール用の Application Access Policy (`New-ApplicationAccessPolicy`、Exchange 側) とは別物。
- テナント管理者が「Graph からのトランスクリプトの取得」を無効にしている場合は、`403 Forbidden` (`GraphAccessToTranscriptsDisabled`) になる。
- 予定表に予定がない会議 (API で作っただけの会議) や、期限切れの会議は取得できない。

---

## 5. 取得 API

### 5.1 主な API

| 用途 | API | 権限 (アプリケーション) |
|---|---|---|
| チームの一覧 (全体) | `GET /teams` | `Team.ReadBasic.All` |
| ユーザーが参加しているチーム | `GET /users/{id}/joinedTeams` | `Team.ReadBasic.All` |
| チャネルの一覧 | `GET /teams/{team-id}/channels` | `Channel.ReadBasic.All` |
| チャネルの投稿の一覧 | `GET /teams/{team-id}/channels/{channel-id}/messages` | `ChannelMessage.Read.All` |
| 投稿への返信の一覧 | `GET /teams/{team-id}/channels/{channel-id}/messages/{message-id}/replies` | `ChannelMessage.Read.All` |
| ユーザーのチャットの一覧 | `GET /users/{id}/chats` | `Chat.ReadBasic.All` |
| チャットのメッセージの一覧 | `GET /chats/{chat-id}/messages` | `Chat.Read.All` |
| 本文の画像 | `GET .../messages/{message-id}/hostedContents/{id}/$value` | メッセージと同じ |
| チャネルのファイルの場所 | `GET /teams/{team-id}/channels/{channel-id}/filesFolder` | `Files.Read.All` |
| 会議のトランスクリプト | `GET /users/{id}/onlineMeetings/{meeting-id}/transcripts` | `OnlineMeetingTranscript.Read.All` |
| プレゼンス | `GET /users/{id}/presence` | `Presence.Read.All` |

委任アクセスでは、ユーザーを起点とする API で `/users/{id}` の代わりに `/me` を使う (`/me/joinedTeams`、`/me/chats` など)。

### 5.2 チャネルの投稿の取得

- `$top` で 1 回の件数を指定する。既定は 20 件、最大 50 件。
- `$expand=replies` で、投稿と一緒に返信を取得できる (1 つの投稿あたり最大 200 件。それ以上は `replies@odata.nextLink` で続きを取得する)。
- **その他のクエリパラメーター (`$filter`、`$orderby` など) は使えない**。日時で絞ることはできない。
- 結果は、**返信を含むスレッド全体の最終更新日時の順** に並ぶ。古い投稿でも、最近返信があれば上に来る。
- 続きは `@odata.nextLink` で取得する (本サンプルはページング未実装)。

### 5.3 チャットのメッセージの取得

- `$top` の最大は 50 件。
- `$orderby` は `lastModifiedDateTime` (既定) と `createdDateTime` の **降順のみ** (昇順は不可)。
- `$filter` は日時の範囲だけ。
  - `lastModifiedDateTime` は `gt` / `lt` の両方を使える。`createdDateTime` は `lt` だけ。
  - **`$orderby` と `$filter` に同じプロパティを指定しないと、`$filter` は無視される**。

```
GET /chats/{chat-id}/messages
  ?$top=50
  &$orderby=lastModifiedDateTime desc
  &$filter=lastModifiedDateTime gt 2026-11-01T00:00:00Z and lastModifiedDateTime lt 2026-12-01T00:00:00Z
```

### 5.4 一括エクスポートと差分取得

チャットやチャネルを 1 つずつたどらずに、まとめて取得する API。どちらも **アプリケーション専用**。

| API | 取得できるもの | 備考 |
|---|---|---|
| `GET /users/{id}/chats/getAllMessages` | ユーザーが参加している全チャット (1 対 1・グループ・会議) のメッセージ | `lastModifiedDateTime` の範囲で絞れる |
| `GET /teams/{team-id}/channels/getAllMessages` | チームの全チャネルのメッセージ | 同上 |
| `GET /users/{id}/chats/getAllMessages/delta` | 上記のチャットのメッセージの差分 (追加・変更分) | **直近 8 か月分のみ**。それより古いものは `getAllMessages` で取得する |

- 結果の並び順は日時順になる保証がない。
- 申請・課金は不要 (3.4 を参照)。
- 中国版では使えない (6 章を参照)。

### 5.5 画像・添付ファイルの取得

| 対象 | 手順 |
|---|---|
| 本文の画像 | 本文の HTML の `<img src>` に書かれた URL (`.../hostedContents/{id}/$value`) を Graph で呼ぶ |
| 添付ファイル | `attachments` の `contentUrl` (SharePoint / OneDrive の URL) をもとに、ドライブの API で取得する |

### 5.6 新しい値を受け取るためのヘッダー

次の値は、`Prefer: include-unknown-enum-members` ヘッダーを付けないと `unknownFutureValue` という値で返る。

| プロパティ | 値 |
|---|---|
| チャネルの `membershipType` | `shared` (共有チャネル) |
| メッセージの `messageType` | `systemEventMessage` (システム通知) |

システム通知と通常の発言を区別したい場合などは、このヘッダーを付ける。

### 5.7 他テナントが関わる会話

- チャネル・チャットのメッセージをアプリケーションアクセスで取得する場合、リクエストは **チャネル・チャットの持ち主のテナントから** 行う必要がある。
- 他テナントが作った共有チャネルや、他テナントの人が作ったチャットは、自テナントのアプリからは取得できない場合がある。

### 5.8 スロットリング (流量制限)

Teams の API には、アプリ全体・テナント・リソース (チーム、チャネル、チャット)・ユーザーの 4 つの単位で上限がある。いずれかを超えると制限される。

| API | アプリ単位 | アプリ・テナント単位 | リソース単位 |
|---|---|---|---|
| チャネルの投稿の一覧 | 200 回/秒 | 20 回/秒 | **チャネルごとに 1 回/秒** |
| チャットのメッセージの一覧 | 200 回/秒 | 20 回/秒 | **チャットごとに 1 回/秒** |
| ユーザーのチャットの一覧 | 200 回/秒 | 20 回/秒 | - (ユーザーごとに 1 回/秒) |
| チャネルの一覧 | 1200 回/秒 | 60 回/秒 | チームごとに 4 回/秒 |

- 上限の約 83% を超える状態が続くと、長い時間枠でも制限される。上限ぎりぎりで流し続けず、指数バックオフで再試行する。
- 1 回の最大件数が 50 件のため、件数の多いチャネルやチャットを遡って取得すると時間がかかる。

---

## 6. 中国版 (21Vianet) での利用可否

中国版では、Teams の API の一部が提供されていない。

| 機能 | グローバル版 | 中国版 |
|---|---|---|
| チーム・チャネル・チャットの一覧 | ○ | ○ |
| チャネルの投稿・返信、チャットのメッセージ | ○ | ○ |
| チャットのメッセージの差分 (`getAllMessages/delta`) | ○ | ○ (API のページ上の表記。一括エクスポートは非対応のため要確認) |
| 一括エクスポート (`getAllMessages`) | ○ | **×** |
| 会議のトランスクリプト | ○ | **×** |
| プレゼンス・通話記録 | ○ | **×** |
| 共有チャネル | ○ | **×** |
| 変更通知 (リアルタイム通知) | ○ | **×** |
| Teams アプリのインストール管理・RSC の付与状況の一覧 | ○ | **×** |
| 本文の画像 (hosted content) | ○ | アプリケーションアクセスでは「hosted content を扱う API は非対応」と記載あり。取得も含むかは要確認 |

- 中国版で使えるのは、主に「チーム → チャネル → メッセージ」「ユーザー → チャット → メッセージ」と 1 つずつたどる取得方法になる。
- グローバル版と中国版の差分全般は、[グローバル版と中国版 (21Vianet) の差分](global-vs-china-differences.md) を参照。

---

## 7. 未確認事項

公開情報では確認できなかった、または実際の環境での確認が必要な事項。

| 事項 | 内容 |
|---|---|
| `chat` レイアウトのチャネル | 投稿と返信の構造や `replies` の API の返り方が、`post` レイアウトと異なるか |
| プライベートチャネルへのアプリケーションアクセス | `ChannelMessage.Read.All` (アプリケーション) で、プライベートチャネルのメッセージも取得できるか (公式ドキュメントに明記なし) |
| チャットの引用返信 | 引用返信がメッセージの中でどう表現されるか (`attachments` の種類など) |
| 中国版の本文の画像 | アプリケーションアクセスで `hostedContents` を取得できるか |
| 中国版のチャットの差分取得 | `getAllMessages/delta` が実際に使えるか |
| 取得できる期間 | 保持ポリシーや削除されたユーザーのチャットなど、古いメッセージがどこまで取得できるか |
| Java SDK の対応状況 | Graph Java SDK v6 で、各 API (特に `getAllMessages`、`hostedContents`) のリクエストを組み立てられるか |

---

## 参考資料

- [Use the Microsoft Graph API to work with Microsoft Teams](https://learn.microsoft.com/en-us/graph/api/resources/teams-api-overview?view=graph-rest-1.0)
- [Microsoft Graph permissions reference](https://learn.microsoft.com/en-us/graph/permissions-reference)
- [channel resource type](https://learn.microsoft.com/en-us/graph/api/resources/channel?view=graph-rest-1.0)
- [chat resource type](https://learn.microsoft.com/en-us/graph/api/resources/chat?view=graph-rest-1.0)
- [chatMessage resource type](https://learn.microsoft.com/en-us/graph/api/resources/chatmessage?view=graph-rest-1.0)
- [chatMessageHostedContent resource type](https://learn.microsoft.com/en-us/graph/api/resources/chatmessagehostedcontent?view=graph-rest-1.0)
- [chatMessageAttachment resource type](https://learn.microsoft.com/en-us/graph/api/resources/chatmessageattachment?view=graph-rest-1.0)
- [List channel messages](https://learn.microsoft.com/en-us/graph/api/channel-list-messages?view=graph-rest-1.0)
- [List replies](https://learn.microsoft.com/en-us/graph/api/chatmessage-list-replies?view=graph-rest-1.0)
- [List messages in a chat](https://learn.microsoft.com/en-us/graph/api/chat-list-messages?view=graph-rest-1.0)
- [chats: getAllMessages](https://learn.microsoft.com/en-us/graph/api/chats-getallmessages?view=graph-rest-1.0)
- [channel: getAllMessages](https://learn.microsoft.com/en-us/graph/api/channel-getallmessages?view=graph-rest-1.0)
- [chatMessage: delta](https://learn.microsoft.com/en-us/graph/api/chatmessage-delta?view=graph-rest-1.0)
- [List hostedContents](https://learn.microsoft.com/en-us/graph/api/chatmessage-list-hostedcontents?view=graph-rest-1.0)
- [List transcripts](https://learn.microsoft.com/en-us/graph/api/onlinemeeting-list-transcripts?view=graph-rest-1.0)
- [Allow applications to access online meetings on behalf of a user](https://learn.microsoft.com/en-us/graph/cloud-communication-online-meeting-application-access-policy)
- [Resource-specific consent for Teams agents and apps](https://learn.microsoft.com/en-us/microsoftteams/platform/graph-api/rsc/resource-specific-consent)
- [Export content with the Microsoft Teams Export APIs](https://learn.microsoft.com/en-us/microsoftteams/export-teams-content)
- [Metered APIs and services in Microsoft Graph](https://learn.microsoft.com/en-us/graph/metered-api-list)
- [Microsoft Graph service-specific throttling limits](https://learn.microsoft.com/en-us/graph/throttling-limits)
- [Microsoft Teams API implementation differences in national clouds](https://learn.microsoft.com/en-us/graph/teamwork-national-cloud-differences)
- [Use the Microsoft Search API to search Teams messages](https://learn.microsoft.com/en-us/graph/search-concept-chat-messages)
- [Overview of Teams and SharePoint integration](https://learn.microsoft.com/en-us/microsoftteams/sharepoint-onedrive-interact)
- [File storage in Microsoft Teams (Microsoft Support)](https://support.microsoft.com/en-us/office/file-storage-in-microsoft-teams-df5cc0a5-d1bb-414c-8870-46c6eb76686a)
- [VB365: Protected Teams API Call Process Changes (申請廃止の経緯)](https://micoolpaul.com/2023/05/19/vb365-protected-teams-api-call-process-changes/)
- [How to Restrict Microsoft Graph API Chat Access to Only Chats Involving a Specific User (Microsoft Q&A)](https://learn.microsoft.com/en-us/answers/questions/4372841/how-to-restrict-microsoft-graph-api-chat-access-to)
