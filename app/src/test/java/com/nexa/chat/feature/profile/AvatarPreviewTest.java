package com.nexa.chat.feature.profile;

import androidx.arch.core.executor.testing.InstantTaskExecutorRule;
import org.junit.Rule;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;

import static org.junit.Assert.*;

public class AvatarPreviewTest {
    @Rule public final InstantTaskExecutorRule main = new InstantTaskExecutorRule();

    @Test public void boundsApplyEvenWhenProviderDoesNotDeclareSize() throws IOException {
        byte[] data = {1, 2, 3};
        assertArrayEquals(data, AvatarPreview.read(new ByteArrayInputStream(data)));
        assertThrows(IOException.class, () -> AvatarPreview.read(null));
        assertThrows(IOException.class, () -> AvatarPreview.read(new ByteArrayInputStream(new byte[0])));
        assertThrows(IOException.class, () -> AvatarPreview.read(
                new ByteArrayInputStream(new byte[AvatarPreview.MAX_BYTES + 1])));
    }

    @Test public void obsoleteFailureCannotReplaceNewSelectionOrCancelledDraft() {
        var model = new ProfileViewModel(Runnable::run, () -> false);
        model.initialize("Name", "");
        model.edit();
        int old = model.beginPreview();
        int latest = model.beginPreview();
        model.finishPreview(old, null);
        assertEquals(ProfileViewModel.AvatarState.LOADING, model.avatarState().getValue());
        model.finishPreview(latest, null);
        assertEquals(ProfileViewModel.AvatarState.ERROR, model.avatarState().getValue());
        int retry = model.beginPreview();
        model.cancel();
        model.edit();
        model.finishPreview(retry, null);
        assertEquals(ProfileViewModel.AvatarState.EMPTY, model.avatarState().getValue());
        model.onCleared();
    }
}
