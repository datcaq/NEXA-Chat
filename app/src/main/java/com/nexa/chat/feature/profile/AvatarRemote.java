package com.nexa.chat.feature.profile;

import android.graphics.Bitmap;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession.SelfProfile;

interface AvatarRemote extends ProfileMutation {
    String PATH = "/api/v1/users/me/avatar";
    interface ImageResult { void finish(boolean available, Bitmap image); }
    Runnable retrieve(SelfProfile owner, ImageResult result);
    Runnable upload(SelfProfile base, AvatarUpload image, Completion done);
}
