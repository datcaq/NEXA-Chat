package com.nexa.chat.feature.home;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.fragment.app.Fragment;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.nexa.chat.BuildConfig;
import com.nexa.chat.R;
import com.nexa.chat.feature.profile.ProfileFragment;
import java.util.function.IntConsumer;

final class AccountMenu {
    private final Context context;
    private final LinearLayout content;
    private LinearLayout card;
    private final HomeFragment host;

    AccountMenu(HomeFragment host, ViewGroup parent) {
        this.host = host;
        context = parent.getContext();
        var scroll = new ScrollView(context);
        content = column();
        content.setPadding(dp(16), dp(4), dp(16), dp(20));
        scroll.addView(content);
        parent.addView(scroll);
    }

    private int dp(int n) { return Math.round(context.getResources().getDisplayMetrics().density * n); }

    private LinearLayout column() {
        var result = new LinearLayout(context);
        result.setOrientation(LinearLayout.VERTICAL);
        return result;
    }

    private GradientDrawable surface(int color, int radius) {
        var bg = new GradientDrawable();
        bg.setColor(context.getColor(color));
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    private TextView text(CharSequence value, int size, int color) {
        var label = new TextView(context);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(context.getColor(color));
        return label;
    }

    private void section(int title) {
        if (title != 0) {
            var heading = text(context.getString(title), 14, R.color.home_secondary);
            heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            heading.setPadding(dp(6), dp(16), 0, dp(7));
            content.addView(heading);
        }
        card = column();
        card.setBackground(surface(R.color.home_surface, 20));
        card.setClipToOutline(true);
        content.addView(card);
    }

    private LinearLayout row(int icon, int title, String subtitle, Runnable action) {
        boolean account = title == R.string.nav_user;
        boolean exit = title == R.string.auth_logout;
        int tint = exit ? R.color.nx_error : R.color.home_accent;
        var line = new LinearLayout(context);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(14), dp(10), dp(14), dp(10));
        line.setMinimumHeight(dp(56));
        var image = new ImageView(context);
        image.setImageResource(icon);
        image.setImageTintList(android.content.res.ColorStateList.valueOf(context.getColor(tint)));
        image.setBackground(surface(R.color.home_accent_container, account ? 32 : 12));
        image.setClipToOutline(true);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setPadding(dp(7),dp(7),dp(7),dp(7));
        int size = dp(account ? 54 : 34);
        line.addView(image, size, size);
        var labels = column();
        labels.setPadding(dp(12),0,dp(8),0);
        var label = text(context.getString(title), account ? 19 : 16, exit ? tint : R.color.home_text);
        if (account) label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        labels.addView(label);
        if (subtitle != null) {
            var summary = text(subtitle, 13, R.color.home_secondary);
            if (title == R.string.nav_theme) summary.setId(R.id.menu_theme_summary);
            labels.addView(summary);
        }
        line.addView(labels, new LinearLayout.LayoutParams(0,-2,1));
        var arrow = new ImageView(context);
        arrow.setImageResource(R.drawable.nx_nav_chevron);
        arrow.setImageTintList(android.content.res.ColorStateList.valueOf(context.getColor(R.color.home_secondary)));
        line.addView(arrow,dp(18),dp(18));
        line.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x20635bff), null, surface(R.color.home_surface, 12)));
        line.setOnClickListener(v -> { if (v.isShown() && host.isResumed()) action.run(); });
        card.addView(line);
        return line;
    }

    void messaging(Runnable unread) {
        section(0);
        row(R.drawable.ic_home_messages,R.string.inbox_unread,null,unread);
        row(R.drawable.ic_home_contacts,R.string.v4_qr,context.getString(R.string.v4_off),() ->
                android.widget.Toast.makeText(context,R.string.v4_off,android.widget.Toast.LENGTH_SHORT).show());
    }

    void populate(Fragment profile, Fragment contacts, Runnable groups, Runnable create, Runnable logout,
                  Runnable openProfile, IntConsumer profileSection, IntConsumer contactSection) {
        var verified = profile instanceof ProfileFragment ? (ProfileFragment) profile : null;
        if (profile != null || logout == null) {
            section(0);
            var identity = row(R.drawable.ic_home_profile, R.string.nav_user,
                    context.getString(R.string.nav_edit), openProfile);
            identity.setId(R.id.home_tab_profile);
            if (verified != null) verified.bindMenuIdentity(
                    (TextView)((LinearLayout)identity.getChildAt(1)).getChildAt(0), (ImageView)identity.getChildAt(0));
        }
        if (create != null || logout == null || contacts != null) section(R.string.nav_connections);
        if (create != null || logout == null)
            row(R.drawable.ic_home_groups, R.string.nav_groups, null, groups).setId(R.id.home_tab_groups);
        if (create != null) row(R.drawable.nx_nav_create, R.string.nav_create, null, create);
        if (contacts != null) row(R.drawable.ic_home_contacts, R.string.nav_invites, null,
                () -> contactSection.accept(R.id.contacts_invitation_title));
        section(R.string.nav_settings);
        int[] modes = {AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.MODE_NIGHT_YES,
                AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM};
        String[] names = {context.getString(R.string.nav_light), context.getString(R.string.nav_dark),
                context.getString(R.string.nav_system)};
        var prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        int mode = prefs.getInt("mode", modes[2]);
        int initial = mode == modes[0] ? 0 : mode == modes[1] ? 1 : 2;
        row(R.drawable.nx_nav_theme, R.string.nav_theme, names[initial], () -> {
                int current = prefs.getInt("mode", modes[2]);
                int index = current == modes[0] ? 0 : current == modes[1] ? 1 : 2;
                new MaterialAlertDialogBuilder(context).setTitle(R.string.nav_theme)
                .setSingleChoiceItems(names, index, (dialog,i) -> {
                    dialog.dismiss();
                    if (index == i) return;
                    prefs.edit().putInt("mode",modes[i]).apply();
                    AppCompatDelegate.setDefaultNightMode(modes[i]);
                    // Choosing the same effective palette may not trigger recreation.
                    if (host.isAdded() && host.getView() != null) {
                        TextView subtitle = host.getView().findViewById(R.id.menu_theme_summary);
                        if (subtitle != null) subtitle.setText(names[i]);
                    }
                }).show();
        });
        if (verified != null) {
            row(R.drawable.nx_nav_language, R.string.nav_language, null, verified::showLanguageSettings);
            row(R.drawable.nx_nav_privacy, R.string.nav_privacy, null,
                    () -> profileSection.accept(R.id.privacy_action));
        }
        if (contacts != null && contacts.getView() != null) {
            ViewGroup blocked = contacts.getView().findViewById(R.id.contacts_outgoing_blocks);
            if (blocked != null && blocked.getChildCount() > 0)
                row(R.drawable.ic_home_contacts, R.string.nav_blocked, null,
                        () -> contactSection.accept(R.id.contacts_outgoing_blocks));
        }
        section(R.string.nav_info);
        String version = context.getString(R.string.nav_version, BuildConfig.VERSION_NAME);
        row(R.drawable.nx_nav_info, R.string.nav_about, version, () ->
                new MaterialAlertDialogBuilder(context).setTitle(R.string.home_brand)
                .setMessage(context.getString(R.string.nav_description) + "\n" + version)
                .setPositiveButton(android.R.string.ok,null).show());
        if (logout != null) {
            section(R.string.nav_account);
            if (verified != null) row(R.drawable.nx_nav_privacy, R.string.v4_security, null, () ->
                    new MaterialAlertDialogBuilder(context).setTitle(R.string.v4_security)
                            .setMessage(R.string.v4_account)
                            .setPositiveButton(R.string.home_profile, (dialog,i) -> {
                                if (host.isResumed()) openProfile.run();
                            })
                            .setNeutralButton(R.string.nav_privacy, (dialog,i) -> {
                                if (host.isResumed()) profileSection.accept(R.id.privacy_action);
                            })
                            .setNegativeButton(android.R.string.cancel, null).show());
            row(R.drawable.nx_nav_exit, R.string.auth_logout, null, () ->
                    new MaterialAlertDialogBuilder(context).setTitle(R.string.nav_confirm)
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(R.string.auth_logout,(dialog,i) -> {
                        if (host.isResumed()) logout.run();
                    }).show()).setId(R.id.menu_logout);
        }
    }
}
