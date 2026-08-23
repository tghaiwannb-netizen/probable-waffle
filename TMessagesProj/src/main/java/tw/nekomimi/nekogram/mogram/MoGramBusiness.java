package tw.nekomimi.nekogram.mogram;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.ui.Business.BusinessChatbotController;

public final class MoGramBusiness {
    private MoGramBusiness() {}

    public static void resolveOfficialBot(int account, Utilities.Callback<TLRPC.User> callback) {
        MessagesController controller = MessagesController.getInstance(account);
        TLObject cached = controller.getUserOrChat(MoGramConfig.OFFICIAL_BUSINESS_BOT_USERNAME);
        if (cached instanceof TLRPC.User && !((TLRPC.User) cached).min) {
            TLRPC.User user = (TLRPC.User) cached;
            callback.run(user.bot && user.bot_business ? user : null);
            return;
        }
        controller.getUserNameResolver().resolve(MoGramConfig.OFFICIAL_BUSINESS_BOT_USERNAME, peerId -> {
            if (peerId == null || peerId <= 0) {
                callback.run(null);
                return;
            }
            TLRPC.User user = controller.getUser(peerId);
            callback.run(user != null && user.bot && user.bot_business ? user : null);
        });
    }

    public static boolean isOfficialBot(TLRPC.User user) {
        return user != null && user.username != null && user.username.equalsIgnoreCase(MoGramConfig.OFFICIAL_BUSINESS_BOT_USERNAME);
    }

    public static boolean isOfficialBotId(int account, long botId) {
        return isOfficialBot(MessagesController.getInstance(account).getUser(botId));
    }

    public static TL_account.TL_businessBotRights makeDefaultRights() {
        // Telegram's current default is exactly the five message-management
        // capabilities shown by the UI: read access plus reply, mark-read,
        // delete-sent, and delete-received. Profile/gift/Stars/story rights stay off.
        return TL_account.TL_businessBotRights.makeDefault();
    }

    public static TL_account.TL_inputBusinessBotRecipients makeDefaultRecipients() {
        TL_account.TL_inputBusinessBotRecipients recipients = new TL_account.TL_inputBusinessBotRecipients();
        // All private chats except explicitly excluded users. With an empty
        // exclusion list this is the broad/default management scope.
        recipients.exclude_selected = true;
        return recipients;
    }

    public static TL_account.TL_inputBusinessBotRecipients copyRecipients(int account, TL_account.TL_businessBotRecipients source) {
        if (source == null) {
            return makeDefaultRecipients();
        }
        TL_account.TL_inputBusinessBotRecipients recipients = new TL_account.TL_inputBusinessBotRecipients();
        recipients.existing_chats = source.existing_chats;
        recipients.new_chats = source.new_chats;
        recipients.contacts = source.contacts;
        recipients.non_contacts = source.non_contacts;
        recipients.exclude_selected = source.exclude_selected;

        MessagesController controller = MessagesController.getInstance(account);
        if (source.users != null) {
            for (Long id : source.users) {
                TLRPC.InputUser inputUser = controller.getInputUser(id);
                if (inputUser != null && !(inputUser instanceof TLRPC.TL_inputUserEmpty)) {
                    recipients.users.add(inputUser);
                }
            }
            if (!recipients.users.isEmpty()) {
                recipients.flags |= 16;
            }
        }
        if (source.exclude_users != null) {
            for (Long id : source.exclude_users) {
                TLRPC.InputUser inputUser = controller.getInputUser(id);
                if (inputUser != null && !(inputUser instanceof TLRPC.TL_inputUserEmpty)) {
                    recipients.exclude_users.add(inputUser);
                }
            }
            if (!recipients.exclude_users.isEmpty()) {
                recipients.flags |= 64;
            }
        }
        return recipients;
    }

    public static void connectOfficialBot(int account, TL_account.TL_inputBusinessBotRecipients recipients, Utilities.Callback<Boolean> callback) {
        resolveOfficialBot(account, bot -> {
            if (bot == null || !bot.bot || !bot.bot_business) {
                callback.run(false);
                return;
            }
            connectBot(account, bot, makeDefaultRights(), recipients == null ? makeDefaultRecipients() : recipients, callback);
        });
    }

    private static void connectBot(
        int account,
        TLRPC.User bot,
        TL_account.TL_businessBotRights rights,
        TL_account.TL_inputBusinessBotRecipients recipients,
        Utilities.Callback<Boolean> callback
    ) {
        if (bot == null) {
            callback.run(false);
            return;
        }
        TL_account.updateConnectedBot req = new TL_account.updateConnectedBot();
        req.deleted = false;
        req.bot = MessagesController.getInstance(account).getInputUser(bot);
        req.rights = rights;
        req.recipients = recipients;
        ConnectionsManager.getInstance(account).sendRequest(req, (res, err) -> AndroidUtilities.runOnUIThread(() -> {
            boolean ok = err == null && res instanceof TLRPC.Updates;
            if (ok) {
                processSuccessfulUpdate(account, res);
            }
            callback.run(ok);
        }));
    }

    public static void disconnectBot(int account, long botId, Utilities.Callback<Boolean> callback) {
        TL_account.updateConnectedBot req = new TL_account.updateConnectedBot();
        req.deleted = true;
        req.bot = MessagesController.getInstance(account).getInputUser(botId);
        req.recipients = new TL_account.TL_inputBusinessBotRecipients();
        ConnectionsManager.getInstance(account).sendRequest(req, (res, err) -> AndroidUtilities.runOnUIThread(() -> {
            boolean ok = err == null && res instanceof TLRPC.Updates;
            if (ok) {
                processSuccessfulUpdate(account, res);
            }
            callback.run(ok);
        }));
    }

    public static void switchToOfficialBot(int account, TL_account.TL_connectedBot currentBot, Utilities.Callback<Boolean> callback) {
        TL_account.TL_inputBusinessBotRecipients recipients = currentBot == null
            ? makeDefaultRecipients()
            : copyRecipients(account, currentBot.recipients);
        switchToOfficialBot(account, currentBot, makeDefaultRights(), recipients, callback);
    }

    public static void switchToOfficialBot(
        int account,
        TL_account.TL_connectedBot currentBot,
        TL_account.TL_businessBotRights newRights,
        TL_account.TL_inputBusinessBotRecipients newRecipients,
        Utilities.Callback<Boolean> callback
    ) {
        if (currentBot == null) {
            resolveOfficialBot(account, officialBot -> {
                if (officialBot == null || !officialBot.bot || !officialBot.bot_business) {
                    callback.run(false);
                    return;
                }
                connectBot(account, officialBot, newRights, newRecipients, callback);
            });
            return;
        }

        // Resolve/validate MoGram's bot before touching the existing connection.
        resolveOfficialBot(account, officialBot -> {
            if (officialBot == null || !officialBot.bot || !officialBot.bot_business) {
                callback.run(false);
                return;
            }

            TL_account.TL_inputBusinessBotRecipients oldRecipients = copyRecipients(account, currentBot.recipients);
            TL_account.TL_businessBotRights oldRights = TL_account.TL_businessBotRights.clone(currentBot.rights);
            TLRPC.User oldBot = MessagesController.getInstance(account).getUser(currentBot.bot_id);

            disconnectBot(account, currentBot.bot_id, disconnected -> {
                if (!disconnected) {
                    callback.run(false);
                    return;
                }
                connectBot(account, officialBot, newRights, newRecipients, connected -> {
                    if (connected) {
                        callback.run(true);
                        return;
                    }
                    // Best-effort rollback if the official bot failed to connect.
                    if (oldBot != null) {
                        connectBot(account, oldBot, oldRights, oldRecipients, ignored -> callback.run(false));
                    } else {
                        callback.run(false);
                    }
                });
            });
        });
    }

    private static void processSuccessfulUpdate(int account, TLObject response) {
        if (response instanceof TLRPC.Updates) {
            Utilities.stageQueue.postRunnable(() -> MessagesController.getInstance(account).processUpdates((TLRPC.Updates) response, false));
        }
        BusinessChatbotController.getInstance(account).invalidate(true);
        MessagesController.getInstance(account).clearFullUsers();
    }
}
