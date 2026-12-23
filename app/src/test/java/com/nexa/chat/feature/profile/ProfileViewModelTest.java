package com.nexa.chat.feature.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertNull;

import androidx.arch.core.executor.testing.InstantTaskExecutorRule;
import org.junit.Rule;
import org.junit.Test;

public class ProfileViewModelTest {
    @Rule public final InstantTaskExecutorRule main = new InstantTaskExecutorRule();

    @Test
    public void checkingDraftNeverCommitsItOrCopiesItIntoAnotherProfile() {
        var a = new ProfileViewModel(task -> { throw new AssertionError("Unexpected write"); }, () -> true);
        a.initialize("Account A", "Server A");
        a.edit();
        a.updateDraft("Draft name", "Draft bio");
        a.validateUnsavedDraft();
        assertEquals(ProfileViewModel.Phase.UNSAVED, a.phase().getValue());
        assertEquals("Draft name", a.visibleName());
        var b = new ProfileViewModel(task -> { throw new AssertionError("Unexpected write"); }, () -> true);
        b.initialize("Account B", "Server B");
        assertEquals("Account B", b.visibleName());
        assertEquals("Server B", b.visibleBio());
        a.cancel();
        assertEquals("Account A", a.visibleName());
        assertEquals("Server A", a.visibleBio());
    }
    @Test public void verifiedDraftRetainsMetadataAndNeverUsesMockSave() throws Exception {
        var profile = com.nexa.chat.feature.auth.session.ProfileSamples.read(java.util.UUID.randomUUID());
        var model = new ProfileViewModel(task -> { throw new AssertionError("Unexpected write"); }, () -> true);
        model.initializeVerified(profile);
        assertEquals("", model.visibleName());
        assertEquals("Bio", model.visibleBio());
        model.edit();
        model.updateDraft("New", "Draft");
        model.initializeVerified(profile);
        model.save();
        assertEquals("New", model.visibleName());
        assertEquals("Draft", model.visibleBio());
        assertEquals(ProfileViewModel.Phase.EDITING, model.phase().getValue());
        assertSame(profile, model.selfProfile());
        assertEquals(9007199254740993L, model.selfProfile().version);
        assertEquals("https://example.invalid/photo", model.selfProfile().avatarUrl);
        model.onCleared();
        assertNull(model.selfProfile());
    }

    @Test
    public void rejectsEmptyAndWhitespaceOnlyNames() {
        assertFalse(ProfileViewModel.hasDisplayName(""));
        assertFalse(ProfileViewModel.hasDisplayName(" \t\n"));
        assertFalse(ProfileViewModel.hasDisplayName("\u00a0\u3000"));
    }

    @Test
    public void acceptsNonBlankNamesWithoutInventingLengthOrScriptPolicy() {
        assertTrue(ProfileViewModel.hasDisplayName("Á"));
        assertTrue(ProfileViewModel.hasDisplayName("山田"));
        assertTrue(ProfileViewModel.hasDisplayName("  Minh An  "));
    }
}
