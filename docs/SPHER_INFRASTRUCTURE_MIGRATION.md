# Spher infrastructure migration map

## Goal

Keep the Telegram-derived Android presentation and interaction patterns while making Spher accounts, chats, messages, media, and realtime delivery use Spher-operated infrastructure. Do not replace the Telegram-derived UI with a reduced custom chat screen.

## Important protocol boundary

The Android client contains Telegram's MTProto networking stack in `TMessagesProj/jni/tgnet` and `ConnectionsManager`. Changing an HTTP API base URL or DNS/IP does not redirect MTProto to an ordinary Express server. A server on the Spher IP would have to implement the compatible MTProto wire protocol, authorization, updates, media, and the Telegram API methods used by the client. The official Telegram server implementation is not supplied by this Android source tree.

Therefore there are two technically distinct routes:
1. Implement and operate an MTProto-compatible server and preserve the existing Telegram RPC client. This is the closest route to keeping all Telegram screens and flows, but it is a major server project and cannot be achieved by changing one IP.
2. Keep the UI and replace the client data/network layer with Spher APIs feature-by-feature. This avoids Telegram infrastructure but requires adapting every feature screen to Spher data models and realtime APIs. The current Express backend is only an initial subset.

Do not claim that Spher is independent while any user-facing data path still calls Telegram DCs or Telegram Bot API.

## Current verified Spher backend coverage (main branch)

The current Express chat module is `spher-chat-api.js` and defines:
- `GET /api/chats`
- `POST /api/chats/direct`
- `GET /api/chats/:chatId/messages`
- `POST /api/chats/:chatId/messages`
- `POST /api/chats/group`
- `POST /api/chats/channel`
- `GET /api/users/search`

Current chat storage consists of `spher_chats`, `spher_chat_members`, and `spher_messages`. Messages currently store a text body and timestamps. This is not yet equivalent to Telegram's full feature set.

The existing Spher client-side API code is in `SpherApi.java`; the custom chat activity calls the routes above. Existing Telegram screens and most Telegram functionality still depend on the original Telegram controllers and MTProto networking.

## Required parity work before calling Spher a full private messenger

1. Identity and sessions: Spher-owned account IDs, phone verification, session lifecycle, logout, device sessions, recovery and abuse controls.
2. Contacts and discovery: contact sync policy, username/number lookup, blocking, privacy settings.
3. Chats: direct, group, channel, membership, roles, permissions, invite links, pinned chats, read state, typing/presence.
4. Messages: edit, delete, replies, forwards, reactions, pins, drafts, search, pagination and delivery/read receipts.
5. Realtime: authenticated WebSocket or another persistent event channel with reconnect, ordering, deduplication and offline catch-up.
6. Media: upload/download, thumbnails, file metadata, size limits, access control and storage lifecycle.
7. Calls and notifications: push delivery, call signaling/media infrastructure, background delivery.
8. Security: rate limits, verification throttles, authorization checks on every chat operation, audit logs, backups and secret management.

## Safe implementation order

- Keep this work on a feature branch; do not merge or publish an APK until CI and device smoke tests pass.
- First map every Telegram RPC/network entry point and every screen/controller that consumes it.
- Choose the server route explicitly (MTProto-compatible server vs Spher-native API migration). Do not mix the two assumptions.
- For Spher-native migration, finish one vertical slice at a time: auth/session -> chat list -> direct messages -> realtime -> groups/channels -> media -> remaining features.
- Keep Telegram-derived UI components intact wherever possible; adapt data sources and view models rather than replacing screens.
- Add tests for authorization boundaries, message ordering, reconnect, and persistence before each milestone.

## Current limitations

- Render's Express service is not an MTProto server.
- The current Spher chat API is a text-chat foundation, not a complete Telegram replacement.
- A successful Android build alone would not prove server independence or feature parity.
- The SMS proof-of-concept in the separate PR is not a complete account migration and must not be treated as such.

## Launch-flow audit on the current feature branch

The current branch still routes the unauthenticated client through Spher's custom login and reduced chat shell:
- `LaunchActivity.getClientNotActivatedFragment()` returns `new SpherPhoneAuthActivity()`.
- After phone verification, `SpherPhoneAuthActivity` saves the Spher session token and opens `new SpherChatsActivity(token)`.
- A saved Spher token is validated and then opens the same custom chat activity.

This confirms that the branch does not yet preserve the original Telegram chat-list/conversation screen flow. The custom activity is a separate implementation, not a replacement data provider for Telegram's existing controllers. Do not treat this routing as the final architecture.

## Next implementation gate

Before changing `LaunchActivity` or the Telegram controllers, produce a call-site inventory for the existing login, contacts, dialogs, messages, updates, files, and calls paths. For each path, record the Telegram RPC methods used, the owning controller/screen, and the equivalent Spher API/event contract. Only then should a feature branch change the data source for one vertical slice. Keep the current branch unmerged until that inventory and the server architecture decision are reviewed.
