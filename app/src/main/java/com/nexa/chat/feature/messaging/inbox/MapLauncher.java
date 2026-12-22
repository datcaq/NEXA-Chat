package com.nexa.chat.feature.messaging.inbox;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;
import com.nexa.chat.R;

final class MapLauncher {
    static void open(Activity host, MapTarget target) {
        if (host.isFinishing() || host.isDestroyed()) return;
        try {
            host.startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("geo:" + target.point + "?q=" + Uri.encode(target.point)))
                    .setPackage("com.google.android.apps.maps"));
        } catch (ActivityNotFoundException | SecurityException missing) {
            try {
                host.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(target.web))
                        .addCategory(Intent.CATEGORY_BROWSABLE));
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                Toast.makeText(host, R.string.media_map_unavailable, Toast.LENGTH_SHORT).show();
            }
        }
    }
}
