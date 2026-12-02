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

    ContactsViewModel(ContactRepository repository, UUID account, BooleanSupplier currentScope) {
        var owner = new Handler(Looper.getMainLooper());
        workflow = new ContactsWorkflow(repository, account, currentScope, worker,
                owner::post, () -> updates.setValue(workflow()));
        updates.setValue(workflow);
    }

    private ContactsWorkflow workflow() { return workflow; }

    @Override protected void onCleared() {
        workflow.close();
        worker.shutdownNow();
    }
}
