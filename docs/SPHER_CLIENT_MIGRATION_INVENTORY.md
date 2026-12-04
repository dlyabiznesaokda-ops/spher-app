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