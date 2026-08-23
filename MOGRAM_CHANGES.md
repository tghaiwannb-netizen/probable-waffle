# MoGram changes

Base: the user-provided `Nekogram-main.zip`.

## Branding

- App display name: **MoGram**.
- Gradle root project name: `MoGram`.
- APK output prefix: `MoGram-...apk`.
- User-facing `Nekogram` brand tokens in locale resource text are replaced with `MoGram` where the original text used the literal Latin product name.
- Nekogram's official-channel username resource is changed to `JiZhangAide`.
- The Android application id is intentionally **not changed**; it remains the upstream `APP_PACKAGE` value unless you change `gradle.properties` yourself.

## Default language

- First launch defaults to Telegram's Simplified Chinese `zh-Hans` remote language pack (`zh_hans` internally).
- Once the user selects another language, that explicit choice is respected on subsequent launches.

## MoGram defaults

Configured in:

`TMessagesProj/src/main/java/tw/nekomimi/nekogram/mogram/MoGramConfig.java`

- Official/default bot: `@JiZhangAide_bot`
- Official Business Bot: `@JiZhangAide_bot`
- Official/default channel: `@JiZhangAide`

Per Telegram account, MoGram performs the following one-time defaults:

- Opens the official channel and then the official bot once, leaving the bot visible.
- Attempts to pin the official bot once.
- It does **not** send `/start` or another message automatically.
- After a successful pin, a later manual unpin is respected and is not forced back.

## Business Bot behavior

- The Business Bot selector no longer searches arbitrary bots; MoGram exposes its configured official Business Bot.
- The official Business Bot defaults to Telegram's existing five-item message-management section:
  - Read messages (required by Telegram UI)
  - Reply to messages
  - Mark messages as read
  - Delete sent messages
  - Delete received messages
- Profile, username, gift, Stars and Stories permissions remain off by default.
- All supported permissions remain editable by the user afterwards.
- Chat recipient scope remains editable.
- The connected Business Bot can still be disconnected.

### No Business Bot currently connected

MoGram shows a first-run confirmation asking whether to enable `@JiZhangAide_bot`. It does not silently grant Business permissions without the user's confirmation.

### Another Business Bot already connected

MoGram shows a confirmation dialog asking whether to switch to the MoGram official Business Bot.

- **Keep current bot**: no change is made and the same bot is not prompted again on every resume.
- **Switch**: the existing Bot is disconnected, then `@JiZhangAide_bot` is connected with the default five message-management permissions.
- The previous chat-management recipient scope is preserved during the switch.
- If connecting the MoGram bot fails after disconnecting, the code makes a best-effort attempt to restore the previous Business Bot and its rights/scope.

## Main implementation files

- `TMessagesProj/src/main/java/tw/nekomimi/nekogram/mogram/MoGramConfig.java`
- `TMessagesProj/src/main/java/tw/nekomimi/nekogram/mogram/MoGramBusiness.java`
- `TMessagesProj/src/main/java/tw/nekomimi/nekogram/mogram/MoGramInitializer.java`
- `TMessagesProj/src/main/java/org/telegram/ui/Business/ChatbotsActivity.java`
- `TMessagesProj/src/main/java/org/telegram/ui/LaunchActivity.java`
- `TMessagesProj/src/main/java/org/telegram/messenger/LocaleController.java`

## Validation performed

- Rebuilt the working tree from a fresh extraction of the uploaded ZIP before applying the final changes.
- Parsed all Android string XML files successfully.
- Checked MoGram resource references and Java brace balance.
- Full Gradle compilation could not be completed in this environment because the Gradle wrapper distribution (`gradle-9.6.1-bin.zip`) is not cached and the execution container cannot resolve `services.gradle.org`.

## 2026-08-23 startup crash hardening

- Removed the MoGram initializer call from `LaunchActivity.onResume()`.
- Runs MoGram first-run/Business checks only after the root `DialogsActivity` is resumed and visible.
- Added per-process deduplication and Activity/window lifecycle guards around the Business state query.
- Changed first-run Simplified Chinese from a synthetic remote locale to bundled `values-zh-rCN` resources (`zh_cn`) so cold start does not depend on remote language-pack initialization order.
- The Business Bot behavior, one-time official bot/channel opening, and pinning behavior are otherwise unchanged.
