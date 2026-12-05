# Spher client migration inventory (initial)

## Scope and rule

The goal is to retain the Telegram-derived screens and interaction components while replacing their data and transport dependencies with Spher-owned services. This is an initial ownership map, not a claim that every call site has been audited. No existing Telegram UI or controller should be deleted as part of the first migration step.

## Current routing blocker

On branch `feature/spher-phone-sms-auth`:
- `LaunchActivity.getClientNotActivatedFragment()` opens `SpherPhoneAuthActivity`.
- `SpherPhoneAuthActivity` stores a Spher session token and opens `SpherChatsActivity`.
- The custom activity draws its own chat list and conversation view using `SpherApi`; it does not feed Spher data into Telegram's original `MessagesController` / `MessagesStorage` pipeline.

Therefore the current flow bypasses the original Telegram chat UI rather than preserving it.

## Existing client ownership map

| User-facing capability | Existing Telegram-derived owner / path | Spher contract needed before switching |
|---|---|---|
| Sign-in and sessions | `LaunchActivity`, `UserConfig`, `ConnectionsManager` authorization flow | Spher phone verification, access/refresh session lifecycle, device sessions, logout and account recovery |
| Dialog list and folders | `MessagesController`, `MessagesStorage`, dialog models and filters; UI consumers include `MainTabsActivity` and `DialogCell` | Dialog list, peer metadata, unread counters, pinned order, folder/filter state, drafts and pagination |
| Conversation history | `MessagesController`, `MessagesStorage`, message models and history loading | Ordered history, cursors, sender/peer IDs, reply/thread metadata, edit/delete state, delivery/read state |
| Sending messages | `SendMessagesHelper` and message composer screens | Idempotent send, client-generated IDs, text/entities, replies, forwards, scheduling, edits and deletes |
| Contacts and discovery | `ContactsController` and contact UI | Spher-number/username lookup, contact import policy, block list and privacy rules |
| Groups and channels | `MessagesController`, chat/channel models, participant and admin screens | Creation, membership, roles, permissions, invite links, moderation, channel posting and membership updates |
| Media and files | `FileLoader`, upload/download helpers and media message models | Authenticated upload/download, metadata, thumbnails, access checks, resumable transfer and retention |
| Live updates | `ConnectionsManager` + update processing in controller/storage layers | Authenticated persistent event stream, sequence numbers, reconnect, deduplication and offline catch-up |
| Calls | VoIP screens and call controllers | Signaling, push wake-up, call state and media relay infrastructure; separate engineering milestone |
| Notifications | Notification and push components integrated with account/session state | Spher push registration, delivery, notification privacy and logout/device revocation |

## Migration sequence

1. **Identity adapter:** define stable Spher user/peer IDs and session APIs. Do not reuse Telegram user IDs as Spher identities.
2. **Dialog read model:** add a Spher-backed repository that can populate the existing dialog models without changing the visual cells.
3. **History + send:** map Spher messages into existing message models and route sends through Spher. Add ordering/idempotency and read receipts before UI rollout.
4. **Realtime:** deliver server updates and reconcile them with local storage; polling alone is not a full messaging update system.
5. **Contacts, groups/channels, media:** migrate each capability with server authorization and tests.
6. **Calls and push:** only after the messaging/data path is stable.

## Current backend gap

The current `spher-chat-api.js` supports basic chat listing, direct/group/channel creation, text history, text send, and numeric Spher-number search. It does not yet provide the contracts above for full parity. In particular, the existing text-message table is not a complete Telegram-compatible message model.

## Acceptance gates

- Existing Telegram-derived chat-list and conversation screens remain the screens users see.
- Spher account/session IDs are used consistently; no Telegram DC authorization is required for Spher accounts.
- Every operation checks session validity and chat membership/role on the server.
- Reconnect, message ordering, duplicate-send prevention, offline catch-up and pagination have automated tests.
- No APK is called ready until CI passes and a real-device smoke test covers sign-in, two-account messaging, app restart and network interruption.

This inventory is deliberately conservative. Exact RPC call sites and model conversion details must be verified in source before each implementation change.
## Verified source call sites (feature branch)

The following source locations were checked directly in the current branch:

- MessagesController.java:
  - loadDialogs(...) builds TL_messages_getDialogs around line 12473 and sends it through the account's ConnectionsManager.
  - Another dialog refresh uses TL_messages_getDialogs around line 12859.
  - Dialog history loading builds TL_messages_getHistory around line 11741.
  - Last-message refresh builds TL_messages_getHistory around line 13941.
  - Read state is sent using TL_messages_readHistory around line 14580.
- SendMessagesHelper.java:
  - Text send builds TL_messages_sendMessage around line 5442.
  - Rich-message send also builds TL_messages_sendMessage around line 5537.
  - The common send/ack pipeline must preserve pending-message IDs, acknowledgements and failure/retry state, not merely POST a text string.
- ContactsController.java:
  - Contact loading builds TL_contacts_getContacts around line 1522 and sends it through ConnectionsManager.
- ChatActivity.java:
  - The existing conversation UI requests history through TL_messages_getHistory (for example around line 4233). The screen expects Telegram message objects and associated controller/storage notifications.
- FileLoader.java:
  - Uploads are coordinated by FileLoader.uploadFile(...); media migration must replace the transport and preserve the file/message lifecycle, not only add an upload URL.

## Why a simple URL swap is not the next safe code change

These call sites exchange generated Telegram TL objects with Telegram's MTProto connection manager. Spher's Express API accepts JSON and currently stores a smaller Spher message record. Those formats and state machines are not interchangeable. Replacing a host/IP or intercepting only the text-send call would leave dialog loading, history, read state, contacts, uploads, retries, updates and many other flows on the Telegram protocol.

The first implementation should therefore be a dedicated Spher data adapter/repository with explicit conversion and tests, followed by wiring one screen/controller path at a time. It must not silently fall back to Telegram DCs for Spher accounts.

## Dialog adapter boundary (source-verified)

The generated client model inspection confirms why the first adapter must not manufacture Telegram peers from Spher IDs:

- `TLRPC.Dialog` contains a typed `Peer`, top-message ID, read-inbox/read-outbox maxima, unread counters, notification settings, folder and draft state.
- `TLRPC.User` and `TLRPC.Chat` carry Telegram-specific identity/profile and channel/group state, including fields such as access hashes and Telegram peer types.
- `TLRPC.Message` uses integer message IDs and typed `from_id` / `peer_id` values, plus delivery, media, reply and entity state.
- The current Spher models deliberately use opaque string IDs (`SpherChat.id`, `SpherMessage.id`, `senderId`) and the REST response currently exposes only a preview and basic text-message fields.

### Safe first adapter contract

The initial Spher dialog adapter should return a Spher-owned read model, not a fabricated `TLRPC.Dialog`:

| Spher field | Adapter representation | Not safe to assume |
|---|---|---|
| `chat.id` | opaque `String` Spher chat ID | Telegram `dialog_id`, `Peer` or numeric chat ID |
| `chat_type` | validated Spher enum (direct/group/channel) | Telegram user/chat/channel constructor |
| `title`, `peer_spher_number` | display metadata | Telegram user profile or access hash |
| `last_message`, `last_message_at` | preview + parsed timestamp | Telegram top-message ID/date |
| future unread/pinned/folder fields | explicit Spher API fields | inferred defaults presented as real Telegram state |

The adapter must preserve opaque IDs end-to-end and keep Spher identity separate from Telegram identity. A later UI bridge can reuse Telegram-derived visual cells only after a deliberate view-model/data-source integration is implemented. It must not inject guessed numeric IDs into `MessagesStorage`, `MessagesController`, or generated TL objects.

### Current implementation boundary

`SpherApi.getChats()` currently parses `items` into `SpherChat`; `SpherChatsActivity` consumes those objects in its own custom list. This confirms that the current implementation is a separate Spher UI shell, not yet the original Telegram dialog-list pipeline. No launch-flow switch or controller interception is safe until the Spher repository, identity mapping, pagination, unread/read state and update contract exist.

## First Spher-native read-state slice

The feature branch now has a minimal server-owned read-receipt contract:

- `spher_chat_reads` stores one monotonically increasing `last_read_message_id` per (chat, user).
- `GET /api/chats` returns `last_message_id`, `last_message_sender_id` and `unread_count`. Unread counts exclude the current user's own messages and count only messages newer than that user's read marker.
- `POST /api/chats/:chatId/read` requires a valid Spher session, verifies membership, verifies that the supplied message belongs to that chat, and advances the marker with `GREATEST` so an older request cannot move it backwards.
- The Android Spher model/API carries those dialog fields and the current Spher conversation screen submits a read marker after loading history.

This is an isolated Spher-native data slice. It does not convert IDs into Telegram IDs and does not yet connect the original Telegram dialog screen. Remaining work includes automated API/database tests, unread badge presentation, realtime delivery, pagination and race/reconnect handling. The branch has not been built or device-tested as part of this change.
