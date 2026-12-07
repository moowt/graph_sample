# Microsoft Graph による Teams データ取得: リソース概要・権限・取得方法

Graph API で Teams のデータを取得する際の、Teams のリソースとデータソース、アプリの登録と権限、アクセス範囲の絞り込み、取得方法を整理する。
バッチ処理での利用を想定し、**アプリケーションアクセス** を前提に記載する (委任アクセスは付録 A で補足し、疎通確認の結果を付録 B に記載)。
2026 年 12 月時点の Microsoft の公開情報に基づくため、導入前に公式ドキュメントで最新の仕様を確認すること。
本サンプルは Teams の取得に未対応 (検討段階)。

---

## 1. Teams のリソース概要

### 1.1 全体像

Graph API で扱う Teams の主なリソースは、次の 4 つ。

| リソース | 概要 | 取得対象になる主なデータ |
|---|---|---|
| **チーム** (`team`) | 部署・プロジェクトなどの単位で作る、メンバーの集まり | チームの一覧、メンバー |
| **チャネル** (`channel`) | チームの中に作る話題ごとの場所 (「一般」など) | チャネルメッセージ (投稿・返信) |
| **チャット** (`chat`) | 1 対 1・グループ・会議ごとの会話 | チャットメッセージ |
| **会議** (`onlineMeeting`) | Teams のオンライン会議 | 会議の予定、トランスクリプト (文字起こし)・録画 |

```
テナント
├─ チーム「営業部」
│   ├─ メンバー (所有者 / メンバー / ゲスト)
│   ├─ チャネル「一般」 (標準)
│   │   └─ チャネルメッセージ (投稿 ─ 返信)
│   ├─ チャネル「管理職」 (プライベート) ← チャネル独自のメンバー
│   └─ チャネル「他社と共同」 (共有)     ← チャネル独自のメンバー
├─ チャット (1 対 1 / グループ / 会議)
│   ├─ メンバー (参加者)
│   └─ チャットメッセージ
└─ ユーザー
    ├─ 予定表 ─ 会議の予定 ─ オンライン会議 ─ トランスクリプト / 録画
    └─ プレゼンス (在席状態)
```

- **チャネルとチャットは別物**。チャネルはチームに属し、チャットはチームと無関係に参加者の間で作られる。API も別系統になる。
- Graph API では、チャネルのメッセージを channel message、チャットのメッセージを chat message と呼ぶ (どちらも型は `chatMessage`)。

### 1.2 Teams 内のデータソース

Teams の画面に表示されるデータは、Microsoft 365 の複数のサービスに分かれて保存されている。Graph API でも、データソースごとに別の API で取得する。

| データ | データソース | Graph の API |
|---|---|---|
| チーム・メンバー | Microsoft 365 グループ | `/teams/...` (チームの ID はグループの ID と同じ) |
| メッセージ本文・本文に貼った画像 | Teams のチャットサービス | `/teams/.../messages`、`/chats/.../messages` |
| チャネルの添付ファイル | SharePoint (チームのサイト) | `/drives/...` |
| チャットの添付ファイル | 送信者の OneDrive | `/drives/...` |
| 会議の予定 | Exchange (予定表) | `/users/{id}/events` |
| オンライン会議・トランスクリプト・録画 | Teams の会議サービス | `/users/{id}/onlineMeetings/...` |

### 1.3 チームとメンバー

チームは、Microsoft 365 グループに Teams の機能を付けたもの。チームを作ると、ファイル保存用の SharePoint サイトも作られる。

チームに追加された人が、チームのメンバーになる。メンバーには「所有者」「メンバー」「ゲスト」の役割があり、Graph API では `roles` で分かる (所有者は `owner`、テナント内のゲストは `guest`、通常のメンバーは空)。

チャネルを見られる人は、チャネルの種類によって異なる (1.4 を参照)。

### 1.4 チャネル

1 つのチームの中に複数のチャネルがある。見られる人の範囲で 3 種類ある (`membershipType`)。

| 種類 | 呼び名 | 見られる人 | ファイルの保存先 |
|---|---|---|---|
| `standard` | 標準チャネル | チームのメンバー全員 | チームの SharePoint サイト (チャネルごとのフォルダー) |
| `private` | プライベートチャネル (鍵付き) | チーム内で、チャネルに追加された人だけ | チャネル専用の SharePoint サイト |
| `shared` | 共有チャネル | チームに関係なく追加された人 (他テナントの人も可) | チャネル専用の SharePoint サイト |

- チームを作ると「一般」チャネル (標準) が必ず作られる。
- 共有チャネルは、チャネルの持ち主のテナントからしか取得できない (4.8 を参照)。
- 表示形式 (`layoutType`: 掲示板型の `post` / チャットのように流れる `chat`) もあるが、API の返り方に影響するかは未確認 (8 章を参照)。

チャネルメッセージは **「投稿」と「返信」の 2 段** で構成される。「投稿 + その返信」のまとまりを **スレッド** と呼ぶ。

```
チャネル「案件A」
 ├─ 投稿「来週の打ち合わせについて」   ← 件名 (subject) を付けられる
 │    ├─ 返信「火曜でどうですか」       ← replyToId = 投稿の ID
 │    └─ 返信「OKです」
 └─ 投稿「資料を共有します」
      └─ 返信「ありがとうございます」
```

- 返信への返信はない。
- メッセージ一覧の API が返すのは **投稿だけ**。返信は別に取得する (4.3 を参照)。

### 1.5 チャット

チャットには 3 種類ある (`chatType`)。どれも同じ API で取得でき、種類はプロパティとして返る。

| 種類 | 概要 |
|---|---|
| `oneOnOne` | 1 対 1 のチャット。メンバーは固定 |
| `group` | グループチャット。後からメンバーを追加・削除できる |
| `meeting` | オンライン会議に付随するチャット (会議チャット)。会議を作ると自動で作られる |

チャットメッセージは **時系列に並ぶだけ** で、スレッドはない。チャットの「返信」機能は元のメッセージを引用して新しいメッセージを送るもので、親子関係にはならない (`replyToId` も使われない)。

### 1.6 会議

Teams の会議は、Exchange の予定と Teams のオンライン会議に分かれ、参加 URL でつながっている。

```
予定表の予定 (event)              ← Exchange。日時・出席者・件名など
 └─ オンライン会議 (onlineMeeting)  ← Teams。予定の onlineMeeting.joinUrl と同じ参加 URL を持つ
     ├─ 会議チャット (chatType=meeting)  ← 通常のチャットと同じ API で取得
     ├─ トランスクリプト (callTranscript)
     └─ 録画 (callRecording)
```

トランスクリプト・録画は、開催者のオンライン会議の下から取得する (4.5 を参照)。

---

## 2. アプリの登録と権限

### 2.1 全体の流れ

Entra ID にアプリを登録して資格情報を作成し、Graph の権限を付与して、資格情報で取得したトークンで Graph API を呼ぶ。流れはメールと同じ ([README](../README.md) の手順 1・2)。

権限は、アプリ登録の「API のアクセス許可」で Microsoft Graph の「アプリケーションの許可」を追加し、管理者の同意を与えて付与する。付与した権限は **テナント全体** が対象になる。対象を特定のチーム・チャットなどに絞る方法は 3 章を参照。

### 2.2 主な権限

| リソース | 権限 | できること |
|---|---|---|
| チーム | `Team.ReadBasic.All` | チームの一覧・名前・説明を読む |
| | `TeamMember.Read.All` | チームのメンバーを読む |
| チャネル | `Channel.ReadBasic.All` | チャネルの一覧・名前・説明を読む |
| | `ChannelMember.Read.All` | チャネルのメンバーを読む |
| | `ChannelMessage.Read.All` | チャネルメッセージ (投稿・返信・本文の画像) を読む |
| チャット | `Chat.ReadBasic.All` | チャットの一覧・名前・メンバーを読む (**メッセージは読めない**) |
| | `ChatMember.Read.All` | チャットのメンバーを読む |
| | `Chat.Read.All` | チャットメッセージ (本文の画像を含む) を読む |
| 会議 | `Calendars.Read` | 予定表 (会議の予定) を読む。Exchange の権限 |
| | `OnlineMeetings.Read.All` | オンライン会議の情報を読む (Application Access Policy の割り当てが必要。3.3 を参照) |
| | `OnlineMeetingTranscript.Read.All` | 会議のトランスクリプトを読む (同上) |
| | `OnlineMeetingRecording.Read.All` | 会議の録画を読む (同上) |
| ファイル | `Files.Read.All` | 添付ファイルの中身 (SharePoint / OneDrive) を読む |
| その他 | `Presence.Read.All` | プレゼンス (在席状態) を読む |
| | `CallRecords.Read.All` | 通話記録を読む |

### 2.3 補足

- **Microsoft への申請・課金は不要**。古い記事や Q&A には、メッセージを読む API (Protected API) の利用申請や、一括エクスポートの従量課金が必要とする記述があるが、申請は 2023 年 5 月、課金は 2025 年 8 月に廃止されている。
- **ライセンス**: Teams のデータがあるのは、Teams のライセンス (Teams を含む Microsoft 365 のプラン、または Teams 単体のライセンス) を持ち、Teams を使っているユーザーだけ。一括エクスポートの API (4.6) については、取得対象のユーザーに Teams のライセンスが割り当てられていることが条件として明記されている。

---

## 3. アクセス範囲の絞り込み

### 3.1 概要

2 章のアプリケーションの許可は、テナント全体が対象になる。範囲を絞る方法は **対象によって異なり**、次の 3 つがある。

| 方法 | 何で絞るか | 効くリソース | アプリケーションの許可との関係 |
|---|---|---|---|
| **RSC** | Teams アプリを追加したチーム・チャネル・チャット | チャネル、チャット、会議 | アプリケーションの許可の **代わりに** 使う |
| **Application Access Policy** (会議用) | ポリシーを割り当てたユーザー (会議の開催者) | 会議 (オンライン会議・トランスクリプト・録画) | アプリケーションの許可に **加えて** 設定する |
| **Exchange Online RBAC for Applications** | スコープに含めたメールボックス | 会議 (予定) | アプリケーションの許可の **代わりに** Exchange 側で付与する |

| リソース | 対象 | RSC | Application Access Policy | Exchange RBAC |
|---|---|---|---|---|
| **チャネル** | 標準チャネル | ○ チーム単位 | - | - |
| | プライベートチャネル・共有チャネル | ○ チャネル単位 | - | - |
| **チャット** | グループチャット | ○ チャット単位 | - | - |
| | 会議チャット | ○ 会議単位 | - | - |
| | 1 対 1 チャット | 未確認 (8 章を参照) | - | - |
| **会議** | オンライン会議・トランスクリプト・録画 | ○ 会議単位 | ○ 開催者単位 (アプリケーションの許可では必須) | - |
| | 予定 | - | - | ○ メールボックス単位 |

**チャネル・チャットを絞るには、Entra ID のアプリケーションの許可を付与せず、RSC だけを使う**。アプリケーションの許可を付与すると、RSC の有無にかかわらずテナント全体が読めてしまう。

### 3.2 RSC (リソース固有の同意)

#### 仕組み

RSC は、権限を **Teams アプリ** に持たせ、そのアプリを **追加したチーム・チャネル・チャットの中だけ** で権限を有効にする仕組み。

- **Teams アプリ**: Teams に追加して使うアプリ (タブやボットなど) の単位。実体は、アプリの情報と必要な権限を書いた **マニフェスト (JSON)** とアイコンをまとめた ZIP ファイル。マニフェストの `webApplicationInfo.id` に、Entra ID のアプリ登録のクライアント ID を書いて紐付ける。
- **インストール (アプリの追加)**: Teams の画面で、チームやチャットに「アプリを追加」する操作。追加するときに RSC の権限への同意を求められ、**追加したチーム・チャットに対してだけ** 権限が与えられる。

```
Entra ID のアプリ登録 (クライアント ID・資格情報)
        ↑ webApplicationInfo.id で紐付け
Teams アプリ (マニフェストに RSC の権限を宣言)
        ├ チーム A に追加    → チーム A のメッセージだけ読める
        ├ チャット X に追加  → チャット X のメッセージだけ読める
        └ チーム B には追加しない → チーム B は読めない
```

プログラムからは、アプリ登録の資格情報でトークンを取得して Graph API を呼ぶ (アプリケーションの許可の場合と同じ)。

アプリケーションの許可との違いは次のとおり。**RSC でも Entra ID のアプリ登録は必要** で、不要になるのは「API のアクセス許可」での権限の追加と管理者の同意。

| | アプリケーションの許可 | RSC |
|---|---|---|
| 権限を宣言する場所 | アプリ登録の「API のアクセス許可」 | Teams アプリのマニフェスト |
| 許可する人 | 管理者 (管理者の同意) | アプリを追加するチーム・チャットの所有者、または管理者 |
| 対象範囲 | テナント全体 | アプリを追加したチーム・チャネル・チャットだけ |

#### 準備の流れ

1. Entra ID にアプリを登録し、資格情報を作成する。「API のアクセス許可」での権限の追加と管理者の同意は行わない。
2. Teams アプリのマニフェストに、アプリ登録のクライアント ID と RSC の権限を書き、アイコンと一緒に ZIP にまとめる。
3. Teams 管理センターで、組織のアプリとしてアップロードする (または、ユーザーによるカスタムアプリのアップロードを許可する)。アプリ登録は同じ組織のものである必要がある。
4. 対象のチーム・チャネル・チャットに、Teams の画面からアプリを追加する (Graph API でも追加できる)。

#### 追加先と対象範囲

| 追加先 | 対象になる範囲 |
|---|---|
| チーム | そのチームの **標準チャネルすべて** |
| プライベートチャネル・共有チャネル | アプリを **明示的に追加したチャネルだけ** (チームに追加しただけでは対象にならない) |
| グループチャット・会議チャット | そのチャット (会議チャットの場合は、関連する会議のトランスクリプト・録画も) |

#### 主な権限 (読み取り)

| 追加先 | 権限 | 対象 |
|---|---|---|
| チーム | `ChannelMessage.Read.Group` | チャネルメッセージ |
| | `ChannelSettings.Read.Group` | チャネルの名前・説明・設定 |
| | `TeamMember.Read.Group` / `ChannelMember.Read.Group` | チーム / チャネルのメンバー |
| | `File.Read.Group` | チャネルのファイル |
| | `ChannelMeetingRecording.Read.Group` | チャネル会議の録画 |
| チャット | `ChatMessage.Read.Chat` | チャットメッセージ |
| | `ChatMember.Read.Chat` | チャットのメンバー |
| | `OnlineMeeting.ReadBasic.Chat` | 関連する会議の基本情報 (名前・日時・開催者・参加 URL) |
| | `OnlineMeetingTranscript.Read.Chat` | 関連する会議のトランスクリプト (チャネル会議は対象外) |
| | `OnlineMeetingRecording.Read.Chat` | 関連する会議の録画 |

#### 注意点

- 所有者が RSC に同意できるかどうかは、管理者の設定で制限できる。組織へのアプリのアップロードにも、管理者の操作 (または許可) が必要。
- 「特定のユーザーが参加しているチャットすべて」のように、条件で自動的に対象を決めることはできない。チャット・チャネルごとにアプリの追加が必要。
- RSC の権限は Entra 管理センターには表示されない。Teams のアプリ情報の画面で確認する。
- Teams アプリの作成・アップロード・追加が必要なため、CLI のサンプルとしては準備が大がかりになる。

### 3.3 Application Access Policy (会議用)

アプリケーションの許可 (`OnlineMeetings.Read.All` など) で会議のデータを取得するには、Teams 管理者がポリシーを作成し、開催者に割り当てる必要がある。割り当てたユーザーが開催者の会議だけが取得できるため、絞り込みの役割も果たす。

- 設定は PowerShell で行う (`New-CsApplicationAccessPolicy`、`Grant-CsApplicationAccessPolicy`。Microsoft Teams PowerShell モジュール)。
- メール用の Application Access Policy (`New-ApplicationAccessPolicy`、Exchange 側) とは別物。
- テナント管理者が「Graph からのトランスクリプトの取得」を無効にしている場合は、`403 Forbidden` (`GraphAccessToTranscriptsDisabled`) になる。

### 3.4 Exchange Online RBAC for Applications (予定)

会議の予定は Exchange のデータのため、メールと同じく Exchange Online RBAC for Applications でメールボックス単位に絞れる (`Application Calendars.Read` などのロール)。設定方法は [メール取得の概要](graph-mail-access-overview.md) の 4 章を参照。

---

## 4. 取得方法

### 4.1 全体像

リソースごとに、上位の入れ物から順にたどって取得する。

```
[チャネルメッセージ]
  /teams                                       チームの一覧
   └─ /teams/{team-id}/channels                チャネルの一覧
       └─ .../channels/{channel-id}/messages   投稿の一覧
           └─ .../messages/{message-id}/replies 返信の一覧

[チャットメッセージ]
  /users/{id}/chats                            ユーザーのチャットの一覧
   └─ /chats/{chat-id}/messages                メッセージの一覧

[会議]
  /users/{id}/events                           予定の一覧 (参加 URL を得る)
   └─ /users/{開催者}/onlineMeetings?$filter=JoinWebUrl eq '...'   オンライン会議
       ├─ .../onlineMeetings/{meeting-id}/transcripts              トランスクリプト
       └─ .../onlineMeetings/{meeting-id}/recordings               録画
```

メッセージに含まれる画像・添付ファイルの取得は 5.3、1 つずつたどらずにまとめて取得する API は 4.6 を参照。

### 4.2 主な API

| リソース | 用途 | API | 権限 |
|---|---|---|---|
| チーム | チームの一覧 | `GET /teams` | `Team.ReadBasic.All` |
| | ユーザーが参加しているチーム | `GET /users/{id}/joinedTeams` | `Team.ReadBasic.All` |
| | チームのメンバー | `GET /teams/{team-id}/members` | `TeamMember.Read.All` |
| チャネル | チャネルの一覧 | `GET /teams/{team-id}/channels` | `Channel.ReadBasic.All` |
| | チャネルのメンバー | `GET .../channels/{channel-id}/members` | `ChannelMember.Read.All` |
| | 投稿の一覧 | `GET .../channels/{channel-id}/messages` | `ChannelMessage.Read.All` |
| | 返信の一覧 | `GET .../messages/{message-id}/replies` | `ChannelMessage.Read.All` |
| チャット | ユーザーのチャットの一覧 | `GET /users/{id}/chats` | `Chat.ReadBasic.All` |
| | チャットのメンバー | `GET /chats/{chat-id}/members` | `ChatMember.Read.All` |
| | メッセージの一覧 | `GET /chats/{chat-id}/messages` | `Chat.Read.All` |
| 会議 | 予定の一覧 | `GET /users/{id}/events` | `Calendars.Read` |
| | オンライン会議 (参加 URL で検索) | `GET /users/{id}/onlineMeetings?$filter=JoinWebUrl eq '{joinWebUrl}'` | `OnlineMeetings.Read.All` |
| | トランスクリプトの一覧 | `GET .../onlineMeetings/{meeting-id}/transcripts` | `OnlineMeetingTranscript.Read.All` |
| | 録画の一覧 | `GET .../onlineMeetings/{meeting-id}/recordings` | `OnlineMeetingRecording.Read.All` |
| その他 | プレゼンス | `GET /users/{id}/presence` | `Presence.Read.All` |

### 4.3 チャネルメッセージの取得

- `$top` で 1 回の件数を指定する (既定 20 件、最大 50 件)。
- `$expand=replies` で、投稿と一緒に返信を取得できる (投稿ごとに最大 200 件。それ以上は `replies@odata.nextLink` で取得)。
- **それ以外のクエリパラメーター (`$filter`、`$orderby` など) は使えない**。日時で絞ることはできない。
- 結果は、**返信を含むスレッド全体の最終更新日時の順** に並ぶ。古い投稿でも、最近返信があれば上に来る。
- 続きは `@odata.nextLink` で取得する (本サンプルはページング未実装)。

### 4.4 チャットメッセージの取得

- `$top` の最大は 50 件。
- `$orderby` は `lastModifiedDateTime` (既定) と `createdDateTime` の **降順のみ**。
- `$filter` は日時の範囲だけ。`lastModifiedDateTime` は `gt` / `lt`、`createdDateTime` は `lt` だけ使える。**`$orderby` と同じプロパティを指定しないと、`$filter` は無視される**。

```
GET /chats/{chat-id}/messages
  ?$top=50
  &$orderby=lastModifiedDateTime desc
  &$filter=lastModifiedDateTime gt 2026-11-01T00:00:00Z and lastModifiedDateTime lt 2026-12-01T00:00:00Z
```

### 4.5 会議の取得

予定からトランスクリプトまでは、次の順にたどる。

1. `GET /users/{id}/events` で予定を取得し、`isOnlineMeeting` が `true` の予定から `onlineMeeting.joinUrl` (参加 URL) を得る。
2. `GET /users/{開催者}/onlineMeetings?$filter=JoinWebUrl eq '{参加 URL}'` で、オンライン会議の ID を得る。
3. `GET /users/{開催者}/onlineMeetings/{meeting-id}/transcripts` (録画は `/recordings`) で一覧を取得し、それぞれの中身を取得する。

- 2・3 は **開催者** のユーザー ID で呼び、開催者に Application Access Policy が割り当てられている必要がある (3.3 を参照)。
- 開催者が開催した全会議のトランスクリプトをまとめて取得する API もある (`GET /users/{id}/onlineMeetings/getAllTranscripts(meetingOrganizerUserId='{id}',...)`。差分取得に対応。チャネル会議は対象外)。
- 予定表に予定がない会議 (API で作っただけの会議) や、期限切れの会議のトランスクリプトは取得できない。

### 4.6 一括エクスポートと差分取得

| API | 取得できるもの | 備考 |
|---|---|---|
| `GET /users/{id}/chats/getAllMessages` | ユーザーが参加している全チャットのメッセージ | `lastModifiedDateTime` の範囲で絞れる |
| `GET /teams/{team-id}/channels/getAllMessages` | チームの全チャネルのメッセージ | 同上 |
| `GET /users/{id}/chats/getAllMessages/delta` | 上記のチャットメッセージの差分 (追加・変更分) | **直近 8 か月分のみ** |

- 結果の並び順は日時順になる保証がない。
- 中国版では使えない (7 章を参照)。

### 4.7 新しい値を受け取るためのヘッダー

次の値は、`Prefer: include-unknown-enum-members` ヘッダーを付けないと `unknownFutureValue` として返る。

| プロパティ | 値 |
|---|---|
| チャネルの `membershipType` | `shared` (共有チャネル) |
| メッセージの `messageType` | `systemEventMessage` (システム通知) |

### 4.8 他テナントが関わる会話

チャネルメッセージ・チャットメッセージを取得するリクエストは、**チャネル・チャットの持ち主のテナントから** 行う必要がある。他テナントが作った共有チャネルやチャットは、自テナントのアプリからは取得できない場合がある。

### 4.9 スロットリング (流量制限)

Teams の API には、アプリ全体・アプリとテナントの組・リソース (チーム、チャネル、チャット)・ユーザーの単位で上限があり、いずれかを超えると制限される。

| API | アプリ単位 | アプリ・テナント単位 | リソース単位 |
|---|---|---|---|
| チャネルの投稿の一覧 | 200 回/秒 | 20 回/秒 | **チャネルごとに 1 回/秒** |
| チャットメッセージの一覧 | 200 回/秒 | 20 回/秒 | **チャットごとに 1 回/秒** |
| ユーザーのチャットの一覧 | 200 回/秒 | 20 回/秒 | - (ユーザーごとに 1 回/秒) |
| チャネルの一覧 | 1200 回/秒 | 60 回/秒 | チームごとに 4 回/秒 |

- 上限の約 83% を超える状態が続くと、長い時間枠でも制限される。指数バックオフで再試行する。
- 1 回の最大件数が 50 件のため、件数の多いチャネル・チャットを遡ると時間がかかる。

---

## 5. メッセージの中身

### 5.1 主なプロパティ

チャネルメッセージ・チャットメッセージとも、同じ型 (`chatMessage`) で返る。

| プロパティ | 内容 |
|---|---|
| `messageType` | `message` (通常の発言) / `systemEventMessage` (「〇〇さんが参加しました」などのシステム通知) など |
| `from` | 送信者 (ユーザー、またはボットなどのアプリ) |
| `body` | 本文。`contentType` が `text` または `html`。**メンションを含むメッセージは必ず HTML**。テキストに変換して取得する指定はない |
| `subject` | 件名 (チャネルの投稿のみ) |
| `createdDateTime` / `lastModifiedDateTime` / `lastEditedDateTime` | 作成日時 / 最終更新日時 / 編集日時 |
| `deletedDateTime` | 削除された日時 (削除済みメッセージは本文が空になる) |
| `replyToId` | 親の投稿の ID (チャネルの返信のみ) |
| `mentions` | メンション |
| `reactions` | リアクション (5.2 を参照) |
| `attachments` | 添付ファイルへの参照、転送されたメッセージ (`forwardedMessageReference`) など |

### 5.2 リアクション

`reactions` には、メッセージに付いたリアクションが 1 件ずつ入る。

| プロパティ | 内容 |
|---|---|
| `reactionType` | 種類。Unicode の絵文字、`custom` (カスタム絵文字)、従来からの `like`・`heart`・`laugh`・`surprised`・`sad`・`angry` |
| `displayName` | リアクションの名前 |
| `reactionContentUrl` | カスタム絵文字の画像の URL |
| `user` | リアクションしたユーザー |
| `createdDateTime` | リアクションした日時 |

### 5.3 画像・添付ファイル

画像の保存先は、「本文に貼ったか」「ファイルとして添付したか」で決まる。

| 送り方 | 保存先 | メッセージ内の表現 | 中身の取得方法 |
|---|---|---|---|
| 本文に直接貼る (スクリーンショットなど) | **メッセージと一体** (チャネル・チャットとも) | 本文の HTML に `<img src=".../hostedContents/{id}/$value">` | その URL を Graph で呼ぶ (メッセージと同じ権限) |
| ファイルとして添付 (チャネル) | チームの SharePoint サイト | `attachments` にファイルへのリンク (`contentType: reference`) | `contentUrl` をもとにドライブの API で取得 (`Files.Read.All`) |
| ファイルとして添付 (チャット) | 送信者の OneDrive (「Microsoft Teams Chat Files」フォルダー)。参加者に共有される | 同上 | 同上 |

- チャットのメッセージを削除しても、OneDrive のファイルは残る (メッセージからの参照が消えるだけ)。
- 送信者が退職して OneDrive が削除されると、チャットの添付ファイルも見られなくなる可能性がある。
- **OneDrive と SharePoint の違い**: OneDrive は個人用、SharePoint はチーム用の保存場所。会社・学校の OneDrive の中身は「各ユーザー専用の SharePoint サイト」で、Graph ではどちらも同じドライブの API (`/users/{id}/drive`、`/groups/{id}/drive`、`/sites/{id}/drive`) で扱える。

---

## 6. メールとの比較

| | メール | チャネルメッセージ | チャットメッセージ |
|---|---|---|---|
| 入れ物の階層 | メールボックス → フォルダー | チーム → チャネル | チャット |
| 入れ物の持ち主 | ユーザー (または共有メールボックス) | チーム | なし (参加者の間で共有) |
| 見られる人 | メールボックスの持ち主と、アクセス権を与えられた人 | チームのメンバー (プライベート・共有チャネルはチャネルのメンバー) | チャットの参加者 |
| メッセージの構造 | フォルダーに 1 件ずつ。`conversationId` で緩くまとまる | 投稿 + 返信 (2 段) | 時系列のみ |
| 件名 | あり | 投稿のみ (任意) | なし |
| 本文の形式 | テキスト / HTML を指定できる | テキスト / HTML (指定不可) | テキスト / HTML (指定不可) |
| 添付ファイル | メールの中にある | SharePoint へのリンク | 送信者の OneDrive へのリンク |
| 日時での絞り込み | できる | **できない** | 一部できる (4.4 を参照) |
| 権限 | `Mail.Read` | `ChannelMessage.Read.All` | `Chat.Read.All` |
| アクセス範囲の絞り込み | Exchange Online RBAC for Applications (メールボックス単位) | RSC (チーム単位・チャネル単位) | RSC (チャット単位) |

---

## 7. 中国版 (21Vianet) での利用可否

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
| Graph API での Teams アプリの追加・RSC の付与状況の一覧 | ○ | **×** |
| 本文の画像 (hosted content) | ○ | アプリケーションアクセスでは「hosted content を扱う API は非対応」と記載あり。取得も含むかは要確認 |

中国版で使えるのは、主に「チーム → チャネル → メッセージ」「ユーザー → チャット → メッセージ」と 1 つずつたどる取得方法になる。
グローバル版と中国版の差分全般は、[グローバル版と中国版 (21Vianet) の差分](global-vs-china-differences.md) を参照。

---

## 8. 未確認事項

| 事項 | 内容 |
|---|---|
| `chat` レイアウトのチャネル | 投稿と返信の構造や `replies` の API の返り方が、`post` レイアウトと異なるか |
| プライベートチャネルへのアプリケーションアクセス | `ChannelMessage.Read.All` で、プライベートチャネルのメッセージも取得できるか (公式ドキュメントに明記なし) |
| 1 対 1 チャットの RSC | 1 対 1 チャットにアプリを追加して、RSC でメッセージを読めるか |
| RSC 用の Teams アプリの最小構成 | タブやボットなどの機能を持たず、RSC の権限だけを宣言した Teams アプリで足りるか |
| チャットの引用返信 | 引用返信がメッセージの中でどう表現されるか |
| 中国版の本文の画像・差分取得 | アプリケーションアクセスで `hostedContents` や `getAllMessages/delta` を使えるか |
| 取得できる期間 | 保持ポリシーや削除されたユーザーのチャットなど、古いメッセージがどこまで取得できるか |
| Java SDK の対応状況 | Graph Java SDK v6 で、各 API (特に `getAllMessages`、`hostedContents`) のリクエストを組み立てられるか |

---

## 付録 A: 委任アクセスの場合 (参考)

ユーザーがサインインして使う場合 (本サンプルの `device-code`) の、アプリケーションアクセスとの違い。

| 項目 | 内容 |
|---|---|
| 読める範囲 | サインインしたユーザーが Teams の画面で見られる範囲。メンバーでないプライベートチャネル・共有チャネルは一覧にも出ない |
| API | ユーザーを起点とする API では `/users/{id}` の代わりに `/me` を使う (`/me/joinedTeams`、`/me/chats`、`/me/events` など) |
| 権限 | 「委任されたアクセス許可」で `Team.ReadBasic.All`、`Channel.ReadBasic.All`、`ChannelMessage.Read.All`、`Chat.ReadBasic`、`Chat.Read`、`OnlineMeetings.Read` など |
| 管理者の同意 | チャネルメッセージ (`ChannelMessage.Read.All`) は **委任でも管理者の同意が必要**。チャット (`Chat.Read`) やチーム・チャネルの一覧はユーザーの同意でよい |
| Application Access Policy | 不要 |
| 使えない API | 一括エクスポート・チャットの差分取得・`getAllTranscripts`・通話記録 (アプリケーション専用) |
| 個人の Microsoft アカウント | Teams の API は **非対応** (`tenant.id=consumers` は使えない) |
| キーワード検索 | Microsoft Search API (`/search/query`) で、サインインしたユーザーのメッセージを検索できる |

---

## 付録 B: 疎通確認の結果

検証用テナントで、アプリケーションアクセスで Graph API を呼び、取得できることを確認した結果。

### B.1 確認の条件

- 確認日: 2026 年 12 月 4 日、12 月 7 日
- 環境: グローバル版の検証用テナント。Teams のライセンスを持つユーザー 1 人と、ゲスト 1 人 (個人用 Microsoft アカウントを招待)
- 認証: アプリケーションアクセス (クライアントシークレットによるクライアント資格情報フロー、スコープ `https://graph.microsoft.com/.default`)
- 権限 (アプリケーションの許可): `Team.ReadBasic.All`、`Channel.ReadBasic.All`、`ChannelMessage.Read.All`、`Chat.Read.All`、`ChatMember.Read.All`、`Files.Read.All`
- 方法: curl で Graph API v1.0 を直接呼ぶ
- テストデータ: チーム 1 つ (標準チャネル 2 つ)、ゲストとの 1 対 1 チャット 1 つ (ゲストからの発言を含む)。12 月 7 日に、古い投稿へのリアクション・投稿と返信の編集・返信と投稿の削除を追加

### B.2 確認結果

| リソース | 確認項目 | API | 結果 |
|---|---|---|---|
| チーム | チームの一覧 | `GET /teams` | ○ |
| チャネル | チャネルの一覧 | `GET /teams/{team-id}/channels` | ○ |
| | 投稿と返信 | `GET .../channels/{channel-id}/messages?$expand=replies` | ○ |
| | リアクション | 上記の応答の `reactions` | ○ |
| | 本文に貼った画像 | `GET .../hostedContents/{id}/$value` | ○ |
| | 削除した返信・投稿 | 投稿の一覧、`GET .../messages/{message-id}/replies` | ○ (`deletedDateTime` 付きで返る) |
| | 削除した投稿の個別取得 | `GET .../messages/{message-id}` | × (`404 NotFound`) |
| | 投稿の一覧の日時による絞り込み | `GET .../channels/{channel-id}/messages?$filter=...` | × (`400`。`$filter` は使えない) |
| | 差分取得の日時による絞り込み | `GET .../channels/{channel-id}/messages/delta?$filter=lastModifiedDateTime gt {日時}` | ○ (v1.0 の公式 REST リファレンスは見当たらない) |
| | チーム全体の一括取得の日時による絞り込み | `GET /teams/{team-id}/channels/getAllMessages?$filter=lastModifiedDateTime gt {日時} and lastModifiedDateTime lt {日時}` | ○ |
| | 添付ファイル (SharePoint) | `GET /shares/{共有 ID}/driveItem`、`GET /drives/{drive-id}/items/{item-id}/content` | ○ |
| チャット | チャットの一覧 | `GET /users/{id}/chats?$expand=members` | ○ |
| | 種類による絞り込み | `GET /users/{id}/chats?$filter=chatType eq 'oneOnOne'` (`'group'` も可) | ○ |
| | 最後のメッセージの日時 | `GET /users/{id}/chats?$expand=lastMessagePreview` | ○ |
| | メッセージの一覧 | `GET /chats/{chat-id}/messages` | ○ |
| | 最終更新日時による絞り込み | `GET /chats/{chat-id}/messages?$orderby=lastModifiedDateTime desc&$filter=lastModifiedDateTime gt {日時}` | ○ |
| | 作成日時による絞り込み (より後) | `$filter=createdDateTime gt {日時}` | × (`400`。作成日時は `lt` だけ使える) |
| | ゲストの発言 | 上記のメッセージの一覧 | ○ |
| | 添付ファイル (OneDrive) | チャネルの添付ファイルと同じ | ○ |
| | 一括エクスポート | `GET /users/{id}/chats/getAllMessages` | ○ |
| | 自分とのチャット | 上記のいずれでも取得できず、ID (`48:notes`) を指定しても `NotFound` | × |

### B.3 分かったこと

**チャネル**

- チャネルの一覧の応答では、`layoutType` が `null` になる (公式ドキュメントに既知の問題として記載あり。個別のチャネルの取得では値が入る)。
- チャネルの投稿の一覧には、システムメッセージ (`systemEventMessage`) が多く含まれる。チームやチャネルの作成・名前の変更などが記録され、種類は `eventDetail` (`teamRenamedEventMessageDetail`、`channelAddedEventMessageDetail` など) で分かる。通常のメッセージだけを扱う場合は、`messageType` で分ける必要がある。
- 返信には `replyToId` (投稿の ID) が入り、投稿には件名 (`subject`) が入る。
- `Prefer: include-unknown-enum-members` ヘッダーを付けないと、システムメッセージの `messageType` は `unknownFutureValue` で返る。

**チャネルの投稿の一覧の並び順**

投稿の一覧は、スレッド (投稿 + 返信) の単位で、**スレッド内で最後に投稿・返信が作成された日時 (`createdDateTime` の最大値) の新しい順** に並んでいた。4.3 に記載した公式ドキュメントの説明 (スレッド全体の最終更新日時の順) とは異なる。

| 操作 | メッセージの `lastModifiedDateTime` | `lastEditedDateTime` | 一覧での順位 |
|---|---|---|---|
| 返信を追加 | 返信の作成日時 (投稿の `lastModifiedDateTime` は変わらない) | - | 先頭に上がる |
| 編集 | 更新される | 更新される | 変わらない |
| リアクションの追加 | 更新される | 変わらない | 変わらない |
| リアクションの追加と削除 (とみられる操作) | 更新される (`reactions` は空のまま) | 変わらない | 変わらない |
| 返信・投稿の削除 | 更新される (削除した日時) | 変わらない | 未確認 (削除したスレッドに、その後の返信があったため) |

- 日時を指定して新しい投稿・返信を取得する場合は、一覧を新しい順にたどり、`createdDateTime` の最大値が指定日時より古いスレッドが出たところで止められる。`lastModifiedDateTime` で判定すると、編集やリアクションで更新された古いスレッドの手前で止まり、取りこぼす可能性がある。
- この方法では、古いスレッドへの編集・リアクションの変化は取得できない。
- 編集とリアクションは、`lastEditedDateTime` で区別できる (編集のときだけ更新される)。

**削除したメッセージ**

- 削除した返信・投稿は、一覧から消えずに返る。ID・送信者 (`from`)・作成日時は残り、本文・件名・添付ファイル・メンション・リアクションは空になる。
- 削除の判定には `deletedDateTime` を使う (`messageType` は `message` のまま)。`lastModifiedDateTime` も削除した日時に更新される。
- 投稿を削除しても、その返信は残り、削除していない返信は本文も取得できる。
- 削除した投稿は、一覧や返信の一覧では返るが、個別取得 (`GET .../messages/{message-id}`) では `404 NotFound` になる。
- 返信は、`$expand=replies` でも返信の一覧 (`/replies`) でも、新しい順に並んでいた。
- 古いスレッドで削除が起きた場合、作成日時の最大値で止める取得方法では反映できない (編集・リアクションと同じ)。

**日時による絞り込み**

- チャネルの投稿の一覧 (`/messages`) は `$filter` を受け付けない (`400 Parameter 'Filter' not supported`)。
- チャネルの差分取得 (`/messages/delta`) は `$filter=lastModifiedDateTime gt {日時}` で絞り込めたが、v1.0 の公式 REST リファレンスが見当たらず、中国版での提供状況も確認できない。返ったのは投稿だけで、返信は含まれなかった。
- チーム全体の一括取得 (`channels/getAllMessages`) は日時で絞り込め、返信も別の 1 件として返った。ただし、権限は `ChannelMessage.Read.All` のみで RSC では使えず、中国版でも使えない。

**画像・添付ファイル**

- 画像でも、写真を選んで送ると (タブレットのアプリから送った場合など) 添付ファイル扱いになり、`attachments` に SharePoint / OneDrive へのリンクが入る。本文に貼り付けた場合だけ `hostedContents` になる。
- 返信の中の画像の URL は `.../messages/{投稿 ID}/replies/{返信 ID}/hostedContents/{id}/$value` の形になる。`<img>` には、元のファイル名 (`alt`) と大きさ (`width`・`height`) も入る。
- 添付ファイルの本体は、`attachments` の `contentUrl` を共有 ID (`u!` + URL を Base64URL でエンコードしたもの) に変換し、`/shares/{共有 ID}/driveItem` でドライブのアイテムを得てから、`/content` で取得できた。
- 本体のダウンロードは、Graph から次のホストにリダイレクトされる。外向きの通信先を制限する環境では、顧客のテナントごとにこれらのホストを許可する必要がある。
  - チャネルの添付ファイル: `{テナント名}.sharepoint.com`
  - チャットの添付ファイル: `{テナント名}-my.sharepoint.com` (OneDrive)
- チャットの添付ファイルは、送信者の OneDrive の「Microsoft Teams チャット ファイル」フォルダーに保存されていた。フォルダー名はユーザーの言語で変わるため、名前に依存した処理は避ける。

**チャット**

- ゲストが参加するチャットでも、自テナントのユーザーが作ったものは取得できる。チャットの `tenantId` は自テナントになり、ゲストのメンバーの `roles` は `guest` になる。
- ゲストの発言も取得できる。送信者 (`from.user`) の `userIdentityType` は社員と同じ `aadUser`、`tenantId` も自テナントになるため、送信者の情報だけではゲストか判別できない。判別するには、チャットのメンバーの `roles` と送信者のユーザー ID を照らし合わせる。
- チャットのメッセージは、`$filter=lastModifiedDateTime gt {日時}` で絞り込める。`createdDateTime` は `gt` を使えないため、作成日時で絞る場合は、最終更新日時で絞った結果をアプリ側で絞り直す。
- チャットの一覧は、`$filter=chatType eq '{種類}'` で種類を絞り込め、`$expand=lastMessagePreview` で最後のメッセージの日時が分かる。
- チャットのメッセージでは `replyToId` は使われない (`null`)。
- 一括エクスポート (`getAllMessages`) の応答には、システムメッセージ (メンバーの追加など) が含まれなかった。チャットのメッセージの一覧 (`/chats/{chat-id}/messages`) には含まれる。
- 自分とのチャットは、アプリケーションアクセスでは取得できなかった。公式ドキュメントに明記はない。

### B.4 確認していない項目

プライベートチャネル、グループチャット、会議 (予定・トランスクリプト)、RSC、`chat` レイアウトのチャネル、返信が 200 件を超えるスレッド、チャットのメッセージの削除、外部アクセス (ゲストではない他テナントの人) とのチャットは確認していない。実環境での確認が必要な事項は 8 章を参照。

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
