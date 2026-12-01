# Microsoft Graph による Teams データ取得: 機能概要・権限・取得方法

Graph API で Teams のデータ (チーム・チャネル・チャット・会議・メッセージなど) を取得する際の、Teams の機能とデータの保存先、アプリの登録と権限、アクセス範囲の絞り込み、取得方法を整理する。
バッチ処理での利用を想定し、**アプリケーションアクセス** を前提に記載する。委任アクセスは付録で補足する。
2026 年 12 月時点の Microsoft の公開情報に基づくため、導入前に公式ドキュメントで最新の仕様を確認すること。
本サンプルは Teams の取得に未対応 (検討段階)。

---

## 1. Teams の機能概要

### 1.1 全体像

Teams の主な機能は、次の 4 つ。

| 機能 | 概要 | 取得対象になる主なデータ |
|---|---|---|
| **チーム** | 部署・プロジェクトなどの単位で作る、メンバーの集まり | チームの一覧、メンバー |
| **チャネル** | チームの中に作る話題ごとの場所 (「一般」など) | チャネルメッセージ (投稿・返信) |
| **チャット** | 1 対 1・グループ・会議ごとの会話 | チャットメッセージ |
| **会議** | Teams のオンライン会議 | 会議の予定、トランスクリプト (文字起こし)・録画 |

```
テナント
├─ チーム「営業部」
│   ├─ メンバー (所有者 / メンバー / ゲスト)
│   ├─ チャネル「一般」 (標準)
│   │   └─ チャネルメッセージ (投稿 ─ 返信)
│   ├─ チャネル「案件A」 (標準)
│   ├─ チャネル「管理職」 (プライベート) ← チャネル独自のメンバー
│   └─ チャネル「他社と共同」 (共有)     ← チャネル独自のメンバー
├─ チーム「開発部」
│
├─ チャット (1 対 1 / グループ / 会議)
│   ├─ メンバー (参加者)
│   └─ チャットメッセージ
│
└─ ユーザー
    ├─ 参加しているチーム・チャット
    ├─ 予定表 ─ 会議の予定 ─ オンライン会議 ─ トランスクリプト / 録画
    └─ プレゼンス (在席状態)
```

- **チャネルとチャットは別物**。チャネルはチームに属し、チャットはチームと無関係に参加者の間で作られる。API も別系統になる。
- Graph API では、チャネルのメッセージを channel message、チャットのメッセージを chat message と呼ぶ (どちらも型は `chatMessage`)。

### 1.2 Teams 内のデータソース

Teams の画面に表示されるデータは、1 か所ではなく、Microsoft 365 の複数のサービスに保存されている。
Graph API でも、データソースごとに別々の API で取得する。

| データ | データソース | Graph の API |
|---|---|---|
| チーム・メンバー | Microsoft 365 グループ | Teams の API (`/teams/...`)。チームの ID はグループの ID と同じ |
| メッセージ本文・本文に貼った画像 | Teams のチャットサービス | Teams の API (`/teams/.../messages`、`/chats/.../messages`) |
| チャネルの添付ファイル | SharePoint (チームのサイト) | ドライブの API (`/drives/...`) |
| チャットの添付ファイル | 送信者の OneDrive | ドライブの API (`/drives/...`) |
| 会議の予定 | Exchange (予定表) | 予定表の API (`/users/{id}/events`) |
| オンライン会議・トランスクリプト・録画 | Teams の会議サービス | オンライン会議の API (`/users/{id}/onlineMeetings/...`) |

- 本文に貼った画像はメッセージと一体で保存され、ファイルとして添付したものは SharePoint / OneDrive に保存される (5.3 を参照)。
- 会議の予定はメールと同じ Exchange のデータのため、権限や範囲の絞り込みもメールと同じ考え方になる。

### 1.3 チームとメンバー

- チームは、Microsoft 365 グループに Teams の機能を付けたもの。チームを作ると、ファイル保存用の SharePoint サイトも作られる。
- メンバーは、チーム・チャネル・チャットのそれぞれにある。

| 対象 | メンバーの決まり方 |
|---|---|
| チーム | チーム (グループ) に追加された人 |
| チャネル | 標準チャネルはチームのメンバー全員。プライベート・共有チャネルはチャネルごとに追加された人 |
| チャット | チャットの参加者 |

- メンバーの役割は `roles` で分かる。所有者は `owner`、テナント内のゲストは `guest`、通常のメンバーは空になる。

### 1.4 チャネル

1 つのチームの中に複数のチャネルがある。チャネルには、見られる人の範囲で 3 種類ある (`membershipType`)。

| 種類 | 呼び名 | 見られる人 | ファイルの保存先 |
|---|---|---|---|
| `standard` | 標準チャネル | チームのメンバー全員 | チームの SharePoint サイト (チャネルごとのフォルダー) |
| `private` | プライベートチャネル (鍵付き) | チーム内で、そのチャネルに追加された人だけ | チャネル専用の SharePoint サイト |
| `shared` | 共有チャネル | チームに関係なく追加された人 (他テナントの人も可) | チャネル専用の SharePoint サイト |

- チームを作ると「一般」チャネル (標準) が必ず作られる。
- 共有チャネルは、**チャネルの持ち主のテナントからしか取得できない** (4.9 を参照)。
- チャネルには表示形式 (`layoutType`: 従来の掲示板型の `post` と、チャットのように流れる `chat`) もある。表示上の違いで、API の返り方に影響するかは未確認 (8 章を参照)。

**チャネルメッセージの構造: 「投稿」と「返信」の 2 段**

```
チャネル「案件A」
 ├─ 投稿「来週の打ち合わせについて」   ← 件名 (subject) を付けられる
 │    ├─ 返信「火曜でどうですか」       ← replyToId = 投稿の ID
 │    └─ 返信「OKです」
 └─ 投稿「資料を共有します」
      └─ 返信「ありがとうございます」
```

- 「投稿 + その返信」のまとまりを **スレッド** と呼ぶ。階層は 2 段までで、返信への返信はない。
- メッセージ一覧の API が返すのは **投稿だけ**。返信は別の API で取得するか、`$expand=replies` で投稿と一緒に取得する (4.3 を参照)。

### 1.5 チャット

チャットには 3 種類ある (`chatType`)。どれも同じ API で取得でき、種類はプロパティとして返る。

| 種類 | 概要 |
|---|---|
| `oneOnOne` | 1 対 1 のチャット。メンバーは固定で、追加・削除できない |
| `group` | グループチャット。後からメンバーを追加・削除できる |
| `meeting` | オンライン会議に付随するチャット (会議チャット)。会議を作ると自動で作られる |

**チャットメッセージの構造: 時系列に並ぶだけ**

```
チャット「山田さん」
  10:00 山田「お疲れさまです」
  10:01 自分「お疲れさまです！」
  10:05 山田「(引用) 例の件ですが…」
```

- スレッドはない。`replyToId` はチャネルの返信にだけ入り、チャットでは使われない。
- チャットの「返信」機能は、元のメッセージを引用して新しいメッセージを送るもので、親子関係にはならない。

### 1.6 会議

Teams の会議は、次の 4 つのデータに分かれている。

```
予定表の予定 (event)              ← Exchange。日時・出席者・件名など
 └─ オンライン会議 (onlineMeeting)  ← Teams。参加 URL (joinWebUrl) で予定とつながる
     ├─ 会議チャット (chat, chatType=meeting)
     ├─ トランスクリプト (callTranscript)
     └─ 録画 (callRecording)
```

| データ | 概要 |
|---|---|
| 会議の予定 | 開催者・出席者の予定表にある予定。`isOnlineMeeting` が `true` の場合、`onlineMeeting.joinUrl` に Teams 会議の参加 URL が入る |
| オンライン会議 | 会議の ID・参加 URL・開催者など。トランスクリプト・録画はこの下にある |
| 会議チャット | 通常のチャットと同じ API で取得する (1.5 を参照) |
| トランスクリプト・録画 | 開催者のオンライン会議の下から取得する |

- 予定からトランスクリプトまでたどる手順は 4.5 を参照。

---

## 2. アプリの登録と権限の付与

### 2.1 基本の流れはメールと同じ

Entra ID にアプリを登録し、資格情報を作成して、Graph の権限を付与する、という流れはメールと同じ。
異なるのは、**付与する権限**、**会議で必要な追加設定**、**アクセス範囲の絞り込み方法** の 3 点。

| 手順 | メール | Teams |
|---|---|---|
| 1. アプリの登録 | Entra ID にアプリを登録する | **同じ** |
| 2. 資格情報の作成 | クライアントシークレットまたは証明書 | **同じ** |
| 3. 権限の付与 | 「API のアクセス許可」で Microsoft Graph の「アプリケーションの許可」を追加し、管理者の同意を与える (`Mail.Read`) | **同じ方法** で Teams の権限を付与する (`ChannelMessage.Read.All`、`Chat.Read.All` など。2.3 を参照) |
| 4. 追加の設定 | なし | 会議のデータを取得する場合は、Application Access Policy の割り当てが **必須** (3.3 を参照) |
| 5. アクセス範囲の絞り込み | Exchange Online RBAC for Applications でメールボックスを限定する | 対象によって方法が異なる。RSC、Application Access Policy、Exchange Online RBAC for Applications (3 章を参照) |
| トークンの取得 | スコープ `https://graph.microsoft.com/.default` | **同じ** |
| ライセンス | 対象ユーザーに Exchange Online のライセンス | 対象ユーザーに Teams のライセンス |

- 1・2 とトークンの取得は、[README](../README.md) の手順 1・2 と、[メール取得の概要](graph-mail-access-overview.md) の 2 章を参照。
- メール用のアプリ登録に Teams の権限を追加して使うこともできる。

### 2.2 権限の付与方法

Teams では、権限の付与方法が 2 通りある。

| 方法 | 権限の宣言 | 同意する人 | 対象範囲 |
|---|---|---|---|
| **Entra ID のアプリケーションの許可** (メールと同じ) | アプリ登録の「API のアクセス許可」 | 管理者 | テナント全体 |
| **RSC** (リソース固有の同意) | Teams アプリのマニフェスト | アプリを追加するチーム・チャットのメンバー (管理者のポリシーで制限可) | アプリを追加したチーム・チャネル・チャットだけ |

- 通常は Entra ID のアプリケーションの許可を使う。対象範囲を絞りたい場合に RSC を使う (3.2 を参照)。

### 2.3 主な権限 (Entra ID のアプリケーションの許可)

| 機能 | 権限 | できること |
|---|---|---|
| チーム | `Team.ReadBasic.All` | 全チームの一覧・名前・説明を読む |
| | `TeamMember.Read.All` | 全チームのメンバーを読む |
| チャネル | `Channel.ReadBasic.All` | 全チャネルの一覧・名前・説明を読む |
| | `ChannelMember.Read.All` | 全チャネルのメンバーを読む |
| | `ChannelMessage.Read.All` | 全チャネルのメッセージ (投稿・返信・本文の画像) を読む |
| チャット | `Chat.ReadBasic.All` | 全チャットの一覧・名前・メンバーを読む。**メッセージは読めない** |
| | `ChatMember.Read.All` | 全チャットのメンバーを読む |
| | `Chat.Read.All` | 全チャットのメッセージ (本文の画像を含む) を読む |
| 会議 | `Calendars.Read` | 全ユーザーの予定表 (会議の予定) を読む。Exchange の権限 |
| | `OnlineMeetings.Read.All` | オンライン会議の情報を読む (要 Application Access Policy) |
| | `OnlineMeetingTranscript.Read.All` | 会議のトランスクリプトを読む (要 Application Access Policy) |
| | `OnlineMeetingRecording.Read.All` | 会議の録画を読む (要 Application Access Policy) |
| ファイル | `Files.Read.All` | 添付ファイルの中身 (SharePoint / OneDrive) を読む |
| その他 | `Presence.Read.All` | プレゼンス (在席状態) を読む |
| | `CallRecords.Read.All` | 通話記録を読む |

- どの権限も、付与するとテナント全体が対象になる。範囲を絞る方法は 3 章を参照。

### 2.4 利用の前提

| 項目 | 内容 |
|---|---|
| 管理者の同意 | すべての権限で必要 |
| ライセンス | 取得対象のユーザーに **Teams のライセンス** が割り当てられている必要がある |

- Microsoft への利用申請や、従量課金の設定は不要。古い記事や Q&A には必要とする記述が残っているが、申請は 2023 年 5 月、課金は 2025 年 8 月に廃止されている。

### 2.5 権限の選び方 (読み取り用途)

| 必要なもの | 選ぶ権限 |
|---|---|
| チーム・チャネルの一覧だけ | `Team.ReadBasic.All`、`Channel.ReadBasic.All` |
| チャネルメッセージ | `ChannelMessage.Read.All` |
| チャットの一覧・メンバーだけ | `Chat.ReadBasic.All` |
| チャットメッセージ | `Chat.Read.All` |
| 添付ファイルの中身も | 上記 + `Files.Read.All` |
| 会議のトランスクリプト | `Calendars.Read` (予定から会議を探す場合) + `OnlineMeetings.Read.All` + `OnlineMeetingTranscript.Read.All` + Application Access Policy |

---

## 3. アクセス範囲の絞り込み

### 3.1 概要

2 章の Entra ID のアプリケーションの許可は、付与するとテナント全体が対象になる。
範囲を絞る方法は **対象によって異なり**、次の 3 つがある。

| 方法 | 何で絞るか | 設定する場所 | 効く機能 |
|---|---|---|---|
| **RSC** (リソース固有の同意) | Teams アプリを追加したチーム・チャネル・チャット | Teams (アプリの追加) | チャネル、チャット、会議 |
| **Application Access Policy** (会議用) | ポリシーを割り当てたユーザー (会議の開催者) | Teams 管理 (PowerShell) | 会議 (オンライン会議・トランスクリプト・録画) |
| **Exchange Online RBAC for Applications** | スコープに含めたメールボックス | Exchange 管理 (PowerShell) | 会議 (予定) |

機能・対象ごとに、使える方法と絞れる単位をまとめると次のとおり。

| 機能 | 対象 | RSC | Application Access Policy | Exchange RBAC |
|---|---|---|---|---|
| **チャネル** | 標準チャネル | ○ **チーム単位** (チームに追加すると全標準チャネルが対象) | - | - |
| | プライベートチャネル | ○ **チャネル単位** (チャネルに追加したものだけ) | - | - |
| | 共有チャネル | ○ **チャネル単位** (チャネルに追加したものだけ) | - | - |
| **チャット** | グループチャット | ○ **チャット単位** | - | - |
| | 会議チャット | ○ **会議単位** | - | - |
| | 1 対 1 チャット | 未確認 (8 章を参照) | - | - |
| **会議** | オンライン会議・トランスクリプト・録画 | ○ 会議単位 (会議チャットに追加)。チャネル会議の録画はチーム単位 | ○ **開催者単位** (アプリケーションの許可を使う場合は必須) | - |
| | 予定 | - | - | ○ **メールボックス単位** |

- **チャネル・チャットには、「テナント全体の権限を付与したうえで、特定のユーザー・チームに絞る」方法がない**。絞るには、Entra ID のアプリケーションの許可を付与せず、RSC だけを使う。
- Exchange Online RBAC for Applications は Exchange のデータ (メール・予定表) だけが対象で、チャネル・チャット・オンライン会議には効かない。
- 会議用の Application Access Policy は、チャネル・チャットのメッセージには効かない。

### 3.2 RSC (リソース固有の同意)

#### 仕組み

RSC は、権限を **Teams アプリ** に持たせ、そのアプリを **追加したチーム・チャネル・チャットの中だけ** で権限が有効になる仕組み。

- **Teams アプリ**: Teams に追加して使うアプリ (Planner のタブやボットなど) の単位。実体は、アプリの情報と必要な権限を書いた **マニフェスト (JSON)** とアイコンをまとめた ZIP ファイル (アプリパッケージ)。マニフェストには、Entra ID のアプリ登録のクライアント ID を書いて紐付ける。
- **インストール (アプリの追加)**: Teams の画面で、チームやチャットに「アプリを追加」する操作。追加するときに、マニフェストに書かれた RSC の権限への同意を求められる。**追加したチーム・チャットに対してだけ** 権限が与えられる。

```
Entra ID のアプリ登録 (クライアント ID・資格情報)   ← メールと同じ
        ↑ クライアント ID で紐付け
Teams アプリ (マニフェストに RSC の権限を宣言)
        │ チーム A に追加 → チーム A のメッセージだけ読める
        │ チャット X に追加 → チャット X のメッセージだけ読める
        └ チーム B には追加しない → チーム B は読めない
```

プログラムからは、メールと同じくアプリ登録の資格情報でトークンを取得して Graph API を呼ぶ。
アプリを追加していないチーム・チャットのデータを読もうとすると、エラーになる。

#### 準備の流れ

1. Entra ID にアプリを登録し、資格情報を作成する (メールと同じ)。Entra ID のアプリケーションの許可 (テナント全体の権限) は付与しない。
2. Teams アプリのマニフェストを作成し、アプリ登録のクライアント ID と RSC の権限を書いて、アイコンと一緒に ZIP にまとめる。
3. Teams 管理センターで、組織のアプリとしてアップロードする (またはユーザーによるカスタムアプリのアップロードを許可する)。
4. 対象のチーム・チャネル・チャットに、Teams の画面からアプリを追加する (Graph API で追加することもできる)。

#### 追加先と対象範囲

| 追加先 | 対象になる範囲 |
|---|---|
| チーム | そのチームの **標準チャネルすべて** (自動的に対象になる) |
| プライベートチャネル・共有チャネル | アプリを **明示的に追加したチャネルだけ** (チームに追加しただけでは対象にならない) |
| グループチャット | そのチャット |
| 会議チャット | そのチャットと、関連する会議 (トランスクリプト・録画など) |

#### 主な権限 (読み取り)

| 追加先 | 権限 | 対象 |
|---|---|---|
| チーム | `ChannelMessage.Read.Group` | チャネルメッセージ |
| | `ChannelSettings.Read.Group` | チャネルの名前・説明・設定 |
| | `TeamMember.Read.Group` / `ChannelMember.Read.Group` | チーム / チャネルのメンバー |
| | `File.Read.Group` | チャネルのファイル |
| | `ChannelMeetingRecording.Read.Group` | チャネル会議の録画 |
| チャット・会議 | `ChatMessage.Read.Chat` | チャットメッセージ |
| | `ChatMember.Read.Chat` | チャットのメンバー |
| | `OnlineMeeting.ReadBasic.Chat` | 関連する会議の基本情報 (名前・日時・開催者・参加 URL) |
| | `OnlineMeetingTranscript.Read.Chat` | 関連する会議のトランスクリプト (チャネル会議は対象外) |
| | `OnlineMeetingRecording.Read.Chat` | 関連する会議の録画 |

#### 注意点

- Entra ID でテナント全体の権限 (`Chat.Read.All` など) を付与していると全体が読めてしまうため、RSC で絞る場合は付与しない。
- 「特定のユーザーが参加しているチャットすべて」のように、条件で自動的に対象を決めることはできない。チャット・チャネルごとにアプリの追加が必要。
- RSC の権限は Entra 管理センターには表示されない。Teams のアプリ情報の画面で確認する。
- Teams アプリの作成・アップロード・追加が必要なため、CLI のサンプルとしては準備が大がかりになる。

### 3.3 Application Access Policy (会議用)

Entra ID のアプリケーションの許可 (`OnlineMeetings.Read.All` など) で会議のデータを取得するには、Teams 管理者がポリシーを作成し、対象ユーザーに割り当てる必要がある。
**割り当てたユーザーが開催者の会議だけ** が取得できるため、絞り込みの役割も果たす。

- 設定は PowerShell で行う (`New-CsApplicationAccessPolicy`、`Grant-CsApplicationAccessPolicy`)。公式手順では Skype for Business PowerShell への接続と記載されている (現在は Microsoft Teams PowerShell モジュールに統合)。
- メール用の Application Access Policy (`New-ApplicationAccessPolicy`、Exchange 側) とは別物。
- テナント管理者が「Graph からのトランスクリプトの取得」を無効にしている場合は、`403 Forbidden` (`GraphAccessToTranscriptsDisabled`) になる。

### 3.4 Exchange Online RBAC for Applications (予定表)

会議の予定は Exchange のデータのため、メールと同じく Exchange Online RBAC for Applications でメールボックス単位に絞れる (`Application Calendars.Read` などのロールを使う)。
設定方法は [メール取得の概要](graph-mail-access-overview.md) の 4 章を参照。

---

## 4. 取得方法

### 4.1 全体像

機能ごとに、上位の入れ物から順にたどって取得する。

```
[チャネルメッセージ]
  /teams                                    チームの一覧
   └─ /teams/{team-id}/channels             チャネルの一覧
       └─ .../channels/{channel-id}/messages     投稿の一覧
           ├─ .../messages/{message-id}/replies       返信の一覧
           └─ .../messages/{message-id}/hostedContents 本文の画像

[チャットメッセージ]
  /users/{id}/chats                         ユーザーのチャットの一覧
   └─ /chats/{chat-id}/messages             メッセージの一覧
       └─ .../messages/{message-id}/hostedContents 本文の画像

[会議]
  /users/{id}/events                        予定の一覧 (参加 URL を得る)
   └─ /users/{id}/onlineMeetings?$filter=JoinWebUrl eq '...'  オンライン会議
       ├─ .../onlineMeetings/{meeting-id}/transcripts  トランスクリプト
       └─ .../onlineMeetings/{meeting-id}/recordings   録画

[添付ファイル] (チャネル・チャット共通)
  メッセージの attachments の URL → /drives/... (SharePoint / OneDrive)
```

1 つずつたどる代わりに、まとめて取得する API (一括エクスポート・差分取得) もある (4.6 を参照)。

### 4.2 主な API

| 機能 | 用途 | API | 権限 |
|---|---|---|---|
| チーム | チームの一覧 (全体) | `GET /teams` | `Team.ReadBasic.All` |
| | ユーザーが参加しているチーム | `GET /users/{id}/joinedTeams` | `Team.ReadBasic.All` |
| | チームのメンバー | `GET /teams/{team-id}/members` | `TeamMember.Read.All` |
| チャネル | チャネルの一覧 | `GET /teams/{team-id}/channels` | `Channel.ReadBasic.All` |
| | チャネルのメンバー | `GET /teams/{team-id}/channels/{channel-id}/members` | `ChannelMember.Read.All` |
| | 投稿の一覧 | `GET /teams/{team-id}/channels/{channel-id}/messages` | `ChannelMessage.Read.All` |
| | 返信の一覧 | `GET .../messages/{message-id}/replies` | `ChannelMessage.Read.All` |
| | ファイルの場所 | `GET /teams/{team-id}/channels/{channel-id}/filesFolder` | `Files.Read.All` |
| チャット | ユーザーのチャットの一覧 | `GET /users/{id}/chats` | `Chat.ReadBasic.All` |
| | チャットのメンバー | `GET /chats/{chat-id}/members` | `ChatMember.Read.All` |
| | メッセージの一覧 | `GET /chats/{chat-id}/messages` | `Chat.Read.All` |
| 会議 | 予定の一覧 | `GET /users/{id}/events` | `Calendars.Read` |
| | オンライン会議 (参加 URL で検索) | `GET /users/{id}/onlineMeetings?$filter=JoinWebUrl eq '{joinWebUrl}'` | `OnlineMeetings.Read.All` |
| | トランスクリプトの一覧 | `GET /users/{id}/onlineMeetings/{meeting-id}/transcripts` | `OnlineMeetingTranscript.Read.All` |
| | 録画の一覧 | `GET /users/{id}/onlineMeetings/{meeting-id}/recordings` | `OnlineMeetingRecording.Read.All` |
| 共通 | 本文の画像 | `GET .../messages/{message-id}/hostedContents/{id}/$value` | メッセージと同じ |
| その他 | プレゼンス | `GET /users/{id}/presence` | `Presence.Read.All` |

### 4.3 チャネルメッセージの取得

- `$top` で 1 回の件数を指定する。既定は 20 件、最大 50 件。
- `$expand=replies` で、投稿と一緒に返信を取得できる (1 つの投稿あたり最大 200 件。それ以上は `replies@odata.nextLink` で続きを取得する)。
- **その他のクエリパラメーター (`$filter`、`$orderby` など) は使えない**。日時で絞ることはできない。
- 結果は、**返信を含むスレッド全体の最終更新日時の順** に並ぶ。古い投稿でも、最近返信があれば上に来る。
- 続きは `@odata.nextLink` で取得する (本サンプルはページング未実装)。

### 4.4 チャットメッセージの取得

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

### 4.5 会議 (予定・トランスクリプト・録画) の取得

予定からトランスクリプトまでは、次の順にたどる。

1. `GET /users/{id}/events` で予定を取得し、`isOnlineMeeting` が `true` の予定の `onlineMeeting.joinUrl` (参加 URL) を得る。
2. `GET /users/{開催者}/onlineMeetings?$filter=JoinWebUrl eq '{参加 URL}'` で、オンライン会議の ID を得る。
3. `GET /users/{開催者}/onlineMeetings/{meeting-id}/transcripts` (録画は `/recordings`) で一覧を取得し、各トランスクリプトの中身を取得する。

- 2・3 は **開催者** のユーザー ID で呼ぶ。開催者に Application Access Policy が割り当てられている必要がある (3.3 を参照)。
- 開催者を指定して、その人が開催した全会議のトランスクリプトをまとめて取得する API もある (`GET /users/{id}/onlineMeetings/getAllTranscripts(meetingOrganizerUserId='{id}',...)`。差分取得にも対応。チャネル会議は対象外)。
- 予定表に予定がない会議 (API で作っただけの会議) や、期限切れの会議のトランスクリプトは取得できない。

### 4.6 一括エクスポートと差分取得

チャット・チャネルを 1 つずつたどらずに、まとめて取得する API。

| API | 取得できるもの | 備考 |
|---|---|---|
| `GET /users/{id}/chats/getAllMessages` | ユーザーが参加している全チャット (1 対 1・グループ・会議) のメッセージ | `lastModifiedDateTime` の範囲で絞れる |
| `GET /teams/{team-id}/channels/getAllMessages` | チームの全チャネルのメッセージ | 同上 |
| `GET /users/{id}/chats/getAllMessages/delta` | 上記のチャットメッセージの差分 (追加・変更分) | **直近 8 か月分のみ**。それより古いものは `getAllMessages` で取得する |

- 結果の並び順は日時順になる保証がない。
- 中国版では使えない (7 章を参照)。

### 4.7 画像・添付ファイルの取得

| 対象 | 手順 |
|---|---|
| 本文の画像 | 本文の HTML の `<img src>` に書かれた URL (`.../hostedContents/{id}/$value`) を Graph で呼ぶ |
| 添付ファイル | `attachments` の `contentUrl` (SharePoint / OneDrive の URL) をもとに、ドライブの API で取得する |

### 4.8 新しい値を受け取るためのヘッダー

次の値は、`Prefer: include-unknown-enum-members` ヘッダーを付けないと `unknownFutureValue` という値で返る。

| プロパティ | 値 |
|---|---|
| チャネルの `membershipType` | `shared` (共有チャネル) |
| メッセージの `messageType` | `systemEventMessage` (システム通知) |

### 4.9 他テナントが関わる会話

- チャネルメッセージ・チャットメッセージを取得するリクエストは、**チャネル・チャットの持ち主のテナントから** 行う必要がある。
- 他テナントが作った共有チャネルや、他テナントの人が作ったチャットは、自テナントのアプリからは取得できない場合がある。

### 4.10 スロットリング (流量制限)

Teams の API には、アプリ全体・テナント・リソース (チーム、チャネル、チャット)・ユーザーの 4 つの単位で上限がある。いずれかを超えると制限される。

| API | アプリ単位 | アプリ・テナント単位 | リソース単位 |
|---|---|---|---|
| チャネルの投稿の一覧 | 200 回/秒 | 20 回/秒 | **チャネルごとに 1 回/秒** |
| チャットメッセージの一覧 | 200 回/秒 | 20 回/秒 | **チャットごとに 1 回/秒** |
| ユーザーのチャットの一覧 | 200 回/秒 | 20 回/秒 | - (ユーザーごとに 1 回/秒) |
| チャネルの一覧 | 1200 回/秒 | 60 回/秒 | チームごとに 4 回/秒 |

- 上限の約 83% を超える状態が続くと、長い時間枠でも制限される。上限ぎりぎりで流し続けず、指数バックオフで再試行する。
- 1 回の最大件数が 50 件のため、件数の多いチャネルやチャットを遡って取得すると時間がかかる。

---

## 5. メッセージの中身

### 5.1 主なプロパティ

チャネルメッセージ・チャットメッセージとも、同じ型 (`chatMessage`) で返る。

| プロパティ | 内容 |
|---|---|
| `messageType` | `message` (通常の発言) / `systemEventMessage` (「〇〇さんが参加しました」などのシステム通知) など |
| `from` | 送信者 (ユーザー、またはボットなどのアプリ) |
| `body` | 本文。`contentType` が `text` または `html`。**メンションを含むメッセージは必ず HTML** |
| `subject` | 件名 (チャネルの投稿のみ) |
| `createdDateTime` / `lastModifiedDateTime` / `lastEditedDateTime` | 作成日時 / 最終更新日時 / 編集日時 |
| `deletedDateTime` | 削除された日時 (削除済みメッセージは本文が空になる) |
| `replyToId` | 親の投稿の ID (チャネルの返信のみ) |
| `mentions` | メンション (誰に宛てたか) |
| `reactions` | リアクション (5.2 を参照) |
| `attachments` | 添付ファイルへの参照、転送されたメッセージ (`forwardedMessageReference`) など |

- メールの `Prefer: outlook.body-content-type="text"` に相当する、本文をテキストに変換する指定はない。

### 5.2 リアクション

`reactions` には、メッセージに付いたリアクションが 1 件ずつ入る。

| プロパティ | 内容 |
|---|---|
| `reactionType` | リアクションの種類。Unicode の絵文字、`custom` (カスタム絵文字)、従来からの `like`・`heart`・`laugh`・`surprised`・`sad`・`angry` |
| `displayName` | リアクションの名前 |
| `reactionContentUrl` | カスタム絵文字の画像の URL |
| `user` | リアクションしたユーザー |
| `createdDateTime` | リアクションした日時 |

### 5.3 画像・添付ファイル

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

---

## 6. メールとの比較

| | メール | チャネルメッセージ | チャットメッセージ |
|---|---|---|---|
| 入れ物の階層 | メールボックス → フォルダー | チーム → チャネル | チャット |
| 入れ物の持ち主 | ユーザー (または共有メールボックス) | チーム | なし (参加者の間で共有) |
| 見られる人 | メールボックスの持ち主と、アクセス権を与えられた人 | チームのメンバー (プライベート・共有チャネルはチャネルのメンバー) | チャットの参加者 |
| 入れ物の種類 | ユーザー / 共有メールボックス | `standard` / `private` / `shared` | `oneOnOne` / `group` / `meeting` |
| メッセージの構造 | フォルダーに 1 件ずつ入る。`conversationId` で緩くまとまる | 投稿 + 返信 (2 段) | 時系列のみ |
| 件名 | あり | 投稿のみ (任意) | なし |
| 本文の形式 | テキスト / HTML を指定できる | テキスト / HTML (指定不可) | テキスト / HTML (指定不可) |
| 本文に貼った画像 | メールの中にある | メッセージと一体 (`hostedContents`) | メッセージと一体 (`hostedContents`) |
| 添付ファイル | メールの中にある | SharePoint へのリンク | 送信者の OneDrive へのリンク |
| 一覧の API | `/users/{id}/messages` | `/teams/{id}/channels/{id}/messages` | `/chats/{id}/messages` |
| 日時での絞り込み | できる (`$filter`) | **できない** | 一部できる (4.4 を参照) |
| 権限 (アプリケーション) | `Mail.Read` | `ChannelMessage.Read.All` | `Chat.Read.All` |
| アクセス範囲の絞り込み | Exchange Online RBAC for Applications (メールボックス単位) | RSC (チーム単位・チャネル単位) | RSC (チャット単位) |

---

## 7. 中国版 (21Vianet) での利用可否

中国版では、Teams の API の一部が提供されていない。

| 機能 | グローバル版 | 中国版 |
|---|---|---|
| チーム・チャネル・チャットの一覧、メンバー | ○ | ○ |
| チャネルメッセージ (投稿・返信)、チャットメッセージ | ○ | ○ |
| チャットメッセージの差分 (`getAllMessages/delta`) | ○ | ○ (API のページ上の表記。一括エクスポートは非対応のため要確認) |
| 一括エクスポート (`getAllMessages`) | ○ | **×** |
| 会議のトランスクリプト (`transcripts`、`getAllTranscripts`) | ○ | **×** |
| プレゼンス・通話記録 | ○ | **×** |
| 共有チャネル | ○ | **×** |
| 変更通知 (リアルタイム通知) | ○ | **×** |
| Teams アプリの追加 (インストール) の管理・RSC の付与状況の一覧 (Graph API) | ○ | **×** |
| 本文の画像 (hosted content) | ○ | アプリケーションアクセスでは「hosted content を扱う API は非対応」と記載あり。取得も含むかは要確認 |

- 中国版で使えるのは、主に「チーム → チャネル → メッセージ」「ユーザー → チャット → メッセージ」と 1 つずつたどる取得方法になる。
- グローバル版と中国版の差分全般は、[グローバル版と中国版 (21Vianet) の差分](global-vs-china-differences.md) を参照。

---

## 8. 未確認事項

公開情報では確認できなかった、または実際の環境での確認が必要な事項。

| 事項 | 内容 |
|---|---|
| `chat` レイアウトのチャネル | 投稿と返信の構造や `replies` の API の返り方が、`post` レイアウトと異なるか |
| プライベートチャネルへのアプリケーションアクセス | `ChannelMessage.Read.All` で、プライベートチャネルのメッセージも取得できるか (公式ドキュメントに明記なし) |
| 1 対 1 チャットの RSC | 1 対 1 チャットにアプリを追加して、RSC でメッセージを読めるか |
| RSC 用の Teams アプリの最小構成 | タブやボットなどの画面機能を持たず、RSC の権限だけを宣言した Teams アプリで足りるか |
| チャットの引用返信 | 引用返信がメッセージの中でどう表現されるか (`attachments` の種類など) |
| 中国版の本文の画像 | アプリケーションアクセスで `hostedContents` を取得できるか |
| 中国版のチャットの差分取得 | `getAllMessages/delta` が実際に使えるか |
| 取得できる期間 | 保持ポリシーや削除されたユーザーのチャットなど、古いメッセージがどこまで取得できるか |
| Java SDK の対応状況 | Graph Java SDK v6 で、各 API (特に `getAllMessages`、`hostedContents`) のリクエストを組み立てられるか |

---

## 付録: 委任アクセスの場合 (参考)

ユーザーがサインインして使う場合 (本サンプルの `device-code`) の、アプリケーションアクセスとの違い。

| 項目 | 内容 |
|---|---|
| 読める範囲 | サインインしたユーザーが Teams の画面で見られる範囲 (参加しているチーム・チャネル・チャット)。メンバーでないプライベートチャネル・共有チャネルは一覧にも出てこない |
| API | ユーザーを起点とする API で `/users/{id}` の代わりに `/me` を使う (`/me/joinedTeams`、`/me/chats`、`/me/events` など)。チャネルは `/teams/{id}/channels/{id}/...` で同じ |
| 権限 | 「委任されたアクセス許可」で `Team.ReadBasic.All`、`Channel.ReadBasic.All`、`ChannelMessage.Read.All`、`Chat.ReadBasic`、`Chat.Read`、`OnlineMeetings.Read` など (チャット系は末尾に `.All` が付かない) |
| 管理者の同意 | チャネルメッセージ (`ChannelMessage.Read.All`) は **委任でも管理者の同意が必要**。チャット (`Chat.Read`) やチーム・チャネルの一覧はユーザーの同意でよい |
| Application Access Policy | 不要 (会議は、サインインしたユーザーがアクセスできるものを取得する) |
| 使えない API | 一括エクスポート (`getAllMessages`)・チャットの差分取得・`getAllTranscripts`・通話記録はアプリケーション専用 |
| 個人の Microsoft アカウント | Teams の API は **非対応** (メールと違い、`tenant.id=consumers` は使えない) |
| キーワード検索 | Microsoft Search API (`/search/query`) で Teams のメッセージを検索できる (委任のみ。対象はサインインしたユーザーのメッセージ) |

---

## 参考資料

- [Use the Microsoft Graph API to work with Microsoft Teams](https://learn.microsoft.com/en-us/graph/api/resources/teams-api-overview?view=graph-rest-1.0)
- [Microsoft Graph permissions reference](https://learn.microsoft.com/en-us/graph/permissions-reference)
- [channel resource type](https://learn.microsoft.com/en-us/graph/api/resources/channel?view=graph-rest-1.0)
- [chat resource type](https://learn.microsoft.com/en-us/graph/api/resources/chat?view=graph-rest-1.0)
- [conversationMember resource type](https://learn.microsoft.com/en-us/graph/api/resources/conversationmember?view=graph-rest-1.0)
- [chatMessage resource type](https://learn.microsoft.com/en-us/graph/api/resources/chatmessage?view=graph-rest-1.0)
- [chatMessageReaction resource type](https://learn.microsoft.com/en-us/graph/api/resources/chatmessagereaction?view=graph-rest-1.0)
- [chatMessageHostedContent resource type](https://learn.microsoft.com/en-us/graph/api/resources/chatmessagehostedcontent?view=graph-rest-1.0)
- [chatMessageAttachment resource type](https://learn.microsoft.com/en-us/graph/api/resources/chatmessageattachment?view=graph-rest-1.0)
- [event resource type](https://learn.microsoft.com/en-us/graph/api/resources/event?view=graph-rest-1.0)
- [List channel messages](https://learn.microsoft.com/en-us/graph/api/channel-list-messages?view=graph-rest-1.0)
- [List replies](https://learn.microsoft.com/en-us/graph/api/chatmessage-list-replies?view=graph-rest-1.0)
- [List messages in a chat](https://learn.microsoft.com/en-us/graph/api/chat-list-messages?view=graph-rest-1.0)
- [List members of a channel](https://learn.microsoft.com/en-us/graph/api/channel-list-members?view=graph-rest-1.0)
- [List members of a chat](https://learn.microsoft.com/en-us/graph/api/chat-list-members?view=graph-rest-1.0)
- [chats: getAllMessages](https://learn.microsoft.com/en-us/graph/api/chats-getallmessages?view=graph-rest-1.0)
- [channel: getAllMessages](https://learn.microsoft.com/en-us/graph/api/channel-getallmessages?view=graph-rest-1.0)
- [chatMessage: delta](https://learn.microsoft.com/en-us/graph/api/chatmessage-delta?view=graph-rest-1.0)
- [List hostedContents](https://learn.microsoft.com/en-us/graph/api/chatmessage-list-hostedcontents?view=graph-rest-1.0)
- [List events](https://learn.microsoft.com/en-us/graph/api/user-list-events?view=graph-rest-1.0)
- [Get onlineMeeting](https://learn.microsoft.com/en-us/graph/api/onlinemeeting-get?view=graph-rest-1.0)
- [List transcripts](https://learn.microsoft.com/en-us/graph/api/onlinemeeting-list-transcripts?view=graph-rest-1.0)
- [List recordings](https://learn.microsoft.com/en-us/graph/api/onlinemeeting-list-recordings?view=graph-rest-1.0)
- [onlineMeeting: getAllTranscripts](https://learn.microsoft.com/en-us/graph/api/onlinemeeting-getalltranscripts?view=graph-rest-1.0)
- [Allow applications to access online meetings on behalf of a user](https://learn.microsoft.com/en-us/graph/cloud-communication-online-meeting-application-access-policy)
- [Resource-specific consent for Teams agents and apps](https://learn.microsoft.com/en-us/microsoftteams/platform/graph-api/rsc/resource-specific-consent)
- [Grant RSC permissions to your app](https://learn.microsoft.com/en-us/microsoftteams/platform/graph-api/rsc/grant-resource-specific-consent)
- [Build apps for shared and private channels](https://learn.microsoft.com/en-us/microsoftteams/platform/build-apps-for-shared-private-channels)
- [Export content with the Microsoft Teams Export APIs](https://learn.microsoft.com/en-us/microsoftteams/export-teams-content)
- [Metered APIs and services in Microsoft Graph](https://learn.microsoft.com/en-us/graph/metered-api-list)
- [Microsoft Graph service-specific throttling limits](https://learn.microsoft.com/en-us/graph/throttling-limits)
- [Microsoft Teams API implementation differences in national clouds](https://learn.microsoft.com/en-us/graph/teamwork-national-cloud-differences)
- [Use the Microsoft Search API to search Teams messages](https://learn.microsoft.com/en-us/graph/search-concept-chat-messages)
- [Overview of Teams and SharePoint integration](https://learn.microsoft.com/en-us/microsoftteams/sharepoint-onedrive-interact)
- [File storage in Microsoft Teams (Microsoft Support)](https://support.microsoft.com/en-us/office/file-storage-in-microsoft-teams-df5cc0a5-d1bb-414c-8870-46c6eb76686a)
- [VB365: Protected Teams API Call Process Changes (申請廃止の経緯)](https://micoolpaul.com/2023/05/19/vb365-protected-teams-api-call-process-changes/)
- [How to Restrict Microsoft Graph API Chat Access to Only Chats Involving a Specific User (Microsoft Q&A)](https://learn.microsoft.com/en-us/answers/questions/4372841/how-to-restrict-microsoft-graph-api-chat-access-to)
