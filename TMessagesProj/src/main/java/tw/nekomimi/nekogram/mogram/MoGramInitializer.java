package tw.nekomimi.nekogram.mogram;

import android.content.SharedPreferences;
import android.os.Build;
import android.view.View;
import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.LaunchActivity;

import java.util.HashSet;
import java.util.Set;

/** MoGram's one-time account defaults and Business Bot switch prompt. */
public final class MoGramInitializer {
    private MoGramInitializer() {}

    private static final Set<Integer> runningAccounts = new HashSet<>();
    private static final Set<Integer> checkedAccountsThisSession = new HashSet<>();
    private static final long[] lastPinAttemptMs = new long[UserConfig.MAX_ACCOUNT_COUNT];

    public static void maybeRun(LaunchActivity activity, int account) {
        try {
            if (!isActivityUsable(activity) || SharedConfig.isWaitingForPasscodeEnter) {
                return;
            }
            UserConfig userConfig = UserConfig.getInstance(account);
            if (!userConfig.isClientActivated() || userConfig.getCurrentUser() == null) {
                return;
            }

            ensureOfficialBotPinned(account, false);

            synchronized (runningAccounts) {
                if (checkedAccountsThisSession.contains(account) || !runningAccounts.add(account)) {
                    return;
                }
            }

            ConnectionsManager.getInstance(account).sendRequest(new TL_account.getConnectedBots(), (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                try {
                    synchronized (runningAccounts) {
                        runningAccounts.remove(account);
                    }
                    if (!isActivityUsable(activity) || !UserConfig.getInstance(account).isClientActivated()) {
                        return;
                    }
                    if (error != null || !(response instanceof TL_account.connectedBots)) {
                        // A failed Business-state query must not block the benign
                        // one-time bot/channel defaults, but it also must not be
                        // interpreted as "no bot connected".
                        openDefaultsOnce(activity, account);
                        return;
                    }

                    synchronized (runningAccounts) {
                        checkedAccountsThisSession.add(account);
                    }
                    TL_account.connectedBots bots = (TL_account.connectedBots) response;
                    MessagesController.getInstance(account).putUsers(bots.users, false);
                    TL_account.TL_connectedBot currentBot = bots.connected_bots.isEmpty() ? null : bots.connected_bots.get(0);
                    handleBusinessBot(activity, account, currentBot, () -> openDefaultsOnce(activity, account));
                } catch (Throwable t) {
                    synchronized (runningAccounts) {
                        runningAccounts.remove(account);
                    }
                    FileLog.e(t);
                }
            }));
        } catch (Throwable t) {
            synchronized (runningAccounts) {
                runningAccounts.remove(account);
            }
            FileLog.e(t);
        }
    }

    private static boolean isActivityUsable(LaunchActivity activity) {
        if (activity == null || activity.isFinishing()) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && activity.isDestroyed()) {
            return false;
        }
        try {
            View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
            return decor != null && decor.isAttachedToWindow();
        } catch (Throwable ignore) {
            return false;
        }
    }

    private static void handleBusinessBot(LaunchActivity activity, int account, TL_account.TL_connectedBot currentBot, Runnable whenDone) {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        long uid = UserConfig.getInstance(account).getClientUserId();
        String setupHandledKey = "mogram_business_setup_handled_" + uid;
        String lastPromptedKey = "mogram_business_last_prompted_" + uid;

        if (currentBot == null) {
            if (preferences.getBoolean(setupHandledKey, false)) {
                // Respect a later manual disconnect. MoGram does not silently
                // reconnect a Business Bot after the first-run choice.
                whenDone.run();
                return;
            }

            new AlertDialog.Builder(activity)
                .setTitle(LocaleController.getString(R.string.MoGramBusinessBotEnableTitle))
                .setMessage(LocaleController.formatString(
                    R.string.MoGramBusinessBotEnableMessage,
                    "@" + MoGramConfig.OFFICIAL_BUSINESS_BOT_USERNAME
                ))
                .setNegativeButton(LocaleController.getString(R.string.MoGramBusinessBotEnableNegative), (dialog, which) -> {
                    preferences.edit().putBoolean(setupHandledKey, true).apply();
                    whenDone.run();
                })
                .setPositiveButton(LocaleController.getString(R.string.MoGramBusinessBotEnablePositive), (dialog, which) -> {
                    MoGramBusiness.connectOfficialBot(account, null, ok -> {
                        // The user made an explicit first-run choice. If Telegram
                        // rejects the connection, they can retry later from the
                        // Business settings page without being nagged on resume.
                        preferences.edit().putBoolean(setupHandledKey, true).apply();
                        whenDone.run();
                    });
                })
                .show();
            return;
        }

        if (MoGramBusiness.isOfficialBotId(account, currentBot.bot_id)) {
            preferences.edit().putBoolean(setupHandledKey, true).apply();
            whenDone.run();
            return;
        }

        long lastPrompted = preferences.getLong(lastPromptedKey, 0L);
        if (lastPrompted == currentBot.bot_id) {
            whenDone.run();
            return;
        }

        TLRPC.User currentUser = MessagesController.getInstance(account).getUser(currentBot.bot_id);
        String currentName;
        if (currentUser != null && !TextUtils.isEmpty(currentUser.username)) {
            currentName = "@" + currentUser.username;
        } else if (currentUser != null) {
            currentName = UserObject.getUserName(currentUser);
        } else {
            currentName = String.valueOf(currentBot.bot_id);
        }

        new AlertDialog.Builder(activity)
            .setTitle(LocaleController.getString(R.string.MoGramBusinessBotSwitchTitle))
            .setMessage(LocaleController.formatString(
                R.string.MoGramBusinessBotSwitchMessage,
                currentName,
                "@" + MoGramConfig.OFFICIAL_BUSINESS_BOT_USERNAME
            ))
            .setNegativeButton(LocaleController.getString(R.string.MoGramBusinessBotSwitchNegative), (dialog, which) -> {
                // Do not keep prompting for the same third-party bot on every
                // resume. A different connected bot will trigger the prompt again.
                preferences.edit().putLong(lastPromptedKey, currentBot.bot_id).apply();
                whenDone.run();
            })
            .setPositiveButton(LocaleController.getString(R.string.MoGramBusinessBotSwitchPositive), (dialog, which) -> {
                preferences.edit().putLong(lastPromptedKey, currentBot.bot_id).apply();
                MoGramBusiness.switchToOfficialBot(account, currentBot, ok -> {
                    if (ok) {
                        preferences.edit().putBoolean(setupHandledKey, true).apply();
                    } else {
                        // Let a later resume offer another attempt if the switch
                        // failed transiently.
                        preferences.edit().remove(lastPromptedKey).apply();
                    }
                    whenDone.run();
                });
            })
            .show();
    }

    private static void openDefaultsOnce(LaunchActivity activity, int account) {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        long uid = UserConfig.getInstance(account).getClientUserId();
        String openedKey = "mogram_defaults_opened_" + uid;
        if (preferences.getBoolean(openedKey, false)) {
            return;
        }

        MessagesController controller = MessagesController.getInstance(account);
        final Long[] botPeer = { null };
        final Long[] channelPeer = { null };
        final boolean[] opening = { false };

        Runnable tryOpen = () -> AndroidUtilities.runOnUIThread(() -> {
            if (opening[0] || botPeer[0] == null || channelPeer[0] == null) {
                return;
            }
            BaseFragment fragment = LaunchActivity.getSafeLastFragment();
            if (fragment == null || !isActivityUsable(activity)) {
                return;
            }
            opening[0] = true;

            // Open the channel first so it remains one step back in the stack;
            // leave the official bot visible to the user.
            controller.openByUserName(MoGramConfig.OFFICIAL_CHANNEL_USERNAME, fragment, 1);
            AndroidUtilities.runOnUIThread(() -> {
                BaseFragment top = LaunchActivity.getSafeLastFragment();
                if (top != null && isActivityUsable(activity)) {
                    controller.openByUserName(MoGramConfig.OFFICIAL_BOT_USERNAME, top, 1);
                    preferences.edit().putBoolean(openedKey, true).apply();
                    // Opening a bot does not send /start. Retry pinning after the
                    // navigation settles in case Telegram has materialized the dialog.
                    AndroidUtilities.runOnUIThread(() -> ensureOfficialBotPinned(account, true), 1500);
                } else {
                    opening[0] = false;
                }
            }, 500);
        });

        controller.getUserNameResolver().resolve(MoGramConfig.OFFICIAL_BOT_USERNAME, peerId -> {
            if (peerId != null && peerId > 0) {
                botPeer[0] = peerId;
                tryOpen.run();
            }
        });
        controller.getUserNameResolver().resolve(MoGramConfig.OFFICIAL_CHANNEL_USERNAME, peerId -> {
            if (peerId != null && peerId < 0) {
                channelPeer[0] = peerId;
                tryOpen.run();
            }
        });
    }

    /**
     * Pin the official bot once. If the user later unpins it, the persisted
     * success flag prevents MoGram from forcing it back to the top.
     */
    private static void ensureOfficialBotPinned(int account, boolean forceRetry) {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        long uid = UserConfig.getInstance(account).getClientUserId();
        String pinnedKey = "mogram_official_bot_pinned_" + uid;
        if (preferences.getBoolean(pinnedKey, false)) {
            return;
        }

        long now = System.currentTimeMillis();
        if (!forceRetry && now - lastPinAttemptMs[account] < 30_000L) {
            return;
        }
        lastPinAttemptMs[account] = now;

        MessagesController controller = MessagesController.getInstance(account);
        controller.getUserNameResolver().resolve(MoGramConfig.OFFICIAL_BOT_USERNAME, peerId -> {
            if (peerId == null || peerId <= 0) {
                return;
            }
            TLRPC.Dialog dialog = controller.dialogs_dict.get(peerId);
            if (dialog != null && dialog.pinned) {
                preferences.edit().putBoolean(pinnedKey, true).apply();
                return;
            }

            TLRPC.InputPeer inputPeer = controller.getInputPeer(peerId);
            if (inputPeer instanceof TLRPC.TL_inputPeerEmpty) {
                return;
            }

            TLRPC.TL_messages_toggleDialogPin req = new TLRPC.TL_messages_toggleDialogPin();
            req.pinned = true;
            TLRPC.TL_inputDialogPeer dialogPeer = new TLRPC.TL_inputDialogPeer();
            dialogPeer.peer = inputPeer;
            req.peer = dialogPeer;
            ConnectionsManager.getInstance(account).sendRequest(req, (res, err) -> AndroidUtilities.runOnUIThread(() -> {
                if (err == null && res instanceof TLRPC.TL_boolTrue) {
                    preferences.edit().putBoolean(pinnedKey, true).apply();
                    controller.loadDialogs(0, 0, 100, false);
                }
            }));
        });
    }
}
