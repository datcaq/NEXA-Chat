package com.nexa.chat.ui;

import android.content.Context;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import com.nexa.chat.R;
import java.util.Locale;

public final class Languages {
    static final String[] TAGS = {"en","vi","","zh-Hans","zh-Hant","ja","ko","th","fr","de","es","id","ru"};
    static final String[] NAMES = {"English","Tiếng Việt","","简体中文","繁體中文","日本語","한국어","ไทย",
            "Français","Deutsch","Español","Bahasa Indonesia","Русский"};

    static int index(String tag) {
        Locale l = Locale.forLanguageTag(tag);
        if ("zh".equals(l.getLanguage())) return tag.contains("Hant") || tag.contains("TW") || tag.contains("HK") ? 4 : 3;
        for (int i = 0; i < TAGS.length; i++)
            if (Locale.forLanguageTag(TAGS[i]).getLanguage().equals(l.getLanguage())) return i;
        return 0;
    }

    public static AlertDialog show(Context ctx) {
        String[] names = NAMES.clone();
        names[2] = ctx.getString(R.string.profile_language_system);
        var locales = AppCompatDelegate.getApplicationLocales();
        int current = locales.isEmpty() ? 2 : index(locales.get(0).toLanguageTag());
        var search = new EditText(ctx);
        search.setHint(R.string.tr_search);
        search.setSingleLine();
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.nx_nav_language,0,0,0);
        search.setCompoundDrawablePadding(20);
        search.setSaveEnabled(false);
        var adapter = new ArrayAdapter<String>(ctx,android.R.layout.simple_list_item_single_choice,
                new java.util.ArrayList<>(java.util.Arrays.asList(names)));
        var dialog = new com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
                .setCustomTitle(search)
                .setSingleChoiceItems(adapter,current,(d,i) -> {
                    String chosen = adapter.getItem(i);
                    int id = java.util.Arrays.asList(names).indexOf(chosen);
                    d.dismiss();
                    if (id >= 0 && id != current)
                        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(TAGS[id]));
                }).setNegativeButton(android.R.string.cancel,null).show();
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s,int a,int b,int c) {}
            public void onTextChanged(CharSequence s,int a,int b,int c) {}
            public void afterTextChanged(android.text.Editable text) {
                String key = InboxFormat.key(text.toString());
                adapter.clear();
                dialog.getListView().clearChoices();
                for (int i=0;i<names.length;i++) {
                    if (InboxFormat.key(names[i]+" "+TAGS[i]+" "+Locale.forLanguageTag(TAGS[i])
                            .getDisplayLanguage(Locale.ENGLISH)).contains(key)) {
                        adapter.add(names[i]);
                        if (i == current) dialog.getListView().setItemChecked(adapter.getCount()-1,true);
                    }
                }
            }
        });
        return dialog;
    }
}
