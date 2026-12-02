package com.nexa.chat.feature.contacts;

import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

public final class ContactsViewModel extends ViewModel {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    final MutableLiveData<ContactsWorkflow> updates = new MutableLiveData<>();
    final ContactsWorkflow workflow;
    final FriendshipWorkflow friends;
    final MutableLiveData<FriendshipWorkflow> friendshipUpdates = new MutableLiveData<>();
    private boolean friendshipStarted;

    ContactsViewModel(ContactRepository repository, UUID account, BooleanSupplier currentScope) {
        var owner = new Handler(Looper.getMainLooper());
        workflow = new ContactsWorkflow(repository, account, currentScope, worker,
                owner::post, this::publishSearch);
        friends = new FriendshipWorkflow(repository instanceof FriendshipRepository
                ? (FriendshipRepository) repository : null, account, currentScope, worker,
                owner::post, this::publishFriendships);
        updates.setValue(workflow);
        friendshipUpdates.setValue(friends);
    }

    void startFriendships() {
        if (!friendshipStarted) {
            friendshipStarted = true;
            friends.refresh();
        }
    }

    private void publishSearch() {
        if (workflow.searchState() == ContactsWorkflow.Search.SESSION_EXPIRED) friends.expire();
        updates.setValue(workflow);
    }

    private void publishFriendships() {
        if (friends.state() == FriendshipWorkflow.State.EXPIRED) workflow.expire();
        friendshipUpdates.setValue(friends);
    }

    @Override protected void onCleared() {
        friends.close();
        workflow.close();
        worker.shutdownNow();
    }
}
