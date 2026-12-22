package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.UUID;

/** Internal ports only. Session list and selected revocation stay in SessionManagement. */
public final class Package2Ports {
    private Package2Ports(){}
    public interface Account {
        void requestRecovery(char[] phone);
        void reset(char[] proof,char[] replacement);
        void requestPhone(Scope owner,char[] phone,char[] password);
        void confirmPhone(Scope owner,char[] phone,char[] proof);
        void deletionIntent(Scope owner,UUID operation,char[] currentPassword,boolean confirmed);
        void cancelDeletion(UUID intent,char[] phone,char[] password);
    }
    public interface Group {
        void cancelInvitation(ChatAdmission owner,UUID invitation);
        void disband(ChatAdmission owner,UUID operation);
    }
    public interface GroupScan extends AutoCloseable {
        interface Preview {
            String title();
            java.time.Instant expires();
            void confirm();
        }
        Preview inspect(String raw);
        void refresh();
        void close();
    }
    public interface Identity {
        interface Display { void show(char[] opaque,long expiresAtMillis); }
        void issue(Scope owner,Display display);
        QrInvitationAdapter.Identity verify(Scope viewer,char[] opaque);
        void revoke(Scope owner);
    }
}
