package com.nexa.chat;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import android.widget.LinearLayout;
import android.widget.Button;
import com.nexa.chat.ui.ChatStyle;
import com.nexa.chat.feature.messaging.model.Conversation;
import com.nexa.chat.feature.messaging.model.ConversationType;
import com.nexa.chat.feature.messaging.repository.ConversationRepository;
import com.nexa.chat.feature.messaging.realtime.DirectConversationListView;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.ui.MessageColumn;
import java.io.FileOutputStream;
import java.time.Instant;
import java.util.Locale;
import org.junit.Test;
import static org.junit.Assert.*;

/** Test-only static layout checks. No account, activity, network or permission fixture. */
public class PremiumLayoutTest {
    @Test public void layoutsAtDifferentWidths() {
        var runner = InstrumentationRegistry.getInstrumentation();
        runner.runOnMainSync(() -> {
            Context app = runner.getTargetContext();
            for (int width : new int[]{320, 412, 600}) {
                for (boolean dark : new boolean[]{false, true}) {
                    Configuration config = new Configuration(app.getResources().getConfiguration());
                    config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                            | (dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
                    config.setLocale(Locale.forLanguageTag(dark ? "vi" : "en"));
                    config.fontScale = width == 320 ? 1.3f : 1f;
                    config.screenWidthDp = width;
                    var themed = new ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_NEXAChat);
                    var inflater = LayoutInflater.from(themed);
                    for (int id : new int[]{R.layout.fragment_auth, R.layout.fragment_contacts,
                            R.layout.fragment_profile, R.layout.fragment_home, R.layout.groups_activity,
                            R.layout.groups_row}) {
                        View root = inflater.inflate(id, null, false);
                        if (id == R.layout.fragment_auth) {
                            ((TextView) root.findViewById(R.id.auth_title)).setText(R.string.auth_sign_in);
                            ((TextView) root.findViewById(R.id.auth_description)).setText(R.string.auth_phone_description);
                            ((TextView) root.findViewById(R.id.auth_submit)).setText(R.string.auth_sign_in);
                            ((TextView) root.findViewById(R.id.auth_switch)).setText(R.string.auth_register);
                        }
                        if (id == R.layout.fragment_profile) {
                            root.findViewById(R.id.profile_notice).setVisibility(View.GONE);
                            root.findViewById(R.id.profile_settings).setVisibility(View.VISIBLE);
                        }
                        if (id == R.layout.groups_row) {
                            ((TextView) root.findViewById(R.id.groups_avatar)).setText("N");
                            ((TextView) root.findViewById(R.id.groups_row_text)).setText("NEXA Studio");
                            ((TextView) root.findViewById(R.id.groups_row_action)).setText(R.string.groups_friends);
                            ((TextView) root.findViewById(R.id.groups_row_secondary)).setText(R.string.groups_incoming);
                        }
                        if (id == R.layout.groups_activity) {
                            ((androidx.appcompat.widget.Toolbar) root.findViewById(R.id.groups_toolbar)).setTitle(R.string.groups_title);
                            ((TextView) root.findViewById(R.id.groups_status)).setText(R.string.groups_session_checking);
                        }
                        if (id == R.layout.fragment_home) {
                            ((TextView) root.findViewById(R.id.home_tab_title)).setText(R.string.home_messages);
                        }
                        draw(root, width, dark, app.getResources().getResourceEntryName(id));
                        if (id == R.layout.fragment_auth) {
                            View button = root.findViewById(R.id.auth_submit);
                            assertTrue(button.getHeight() >= 48 * config.densityDpi / 160);
                        }
                    }
                    MessageColumn column = new MessageColumn(themed);
                    column.message("NEXA Chat", false, Instant.EPOCH);
                    column.message(themed.getString(R.string.auth_phone_description), true, Instant.EPOCH);
                    assertEquals(5, column.getChildCount());
                    draw(column, width, dark, "bubble_sample");
                    column.message(themed.getString(R.string.messaging_realtime_unavailable), false, Instant.EPOCH);
                    column.message("NEXA Chat", true, Instant.EPOCH);
                    draw(column, width, dark, "timeline");
                    column.reset();
                    assertEquals(0, column.getChildCount());
                }
            }
        });
    }

    @Test public void componentPreviews() {
        var run = InstrumentationRegistry.getInstrumentation();
        for (boolean dark : new boolean[]{false, true}) {
            var ref = new java.util.concurrent.atomic.AtomicReference<DirectConversationListView>();
            run.runOnMainSync(() -> {
                Context app = run.getTargetContext();
                Configuration c = new Configuration(app.getResources().getConfiguration());
                c.uiMode = (c.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                        | (dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
                c.setLocale(Locale.forLanguageTag(dark ? "vi" : "en"));
                var ctx = new ContextThemeWrapper(app.createConfigurationContext(c), R.style.Theme_NEXAChat);
                var repo = (ConversationRepository) java.lang.reflect.Proxy.newProxyInstance(
                        ConversationRepository.class.getClassLoader(), new Class<?>[]{ConversationRepository.class},
                        (proxy, method, args) -> {
                            if (!method.getName().equals("listConversations")) throw new AssertionError();
                            var list = new java.util.ArrayList<Conversation>();
                            for (String name : new String[]{"Minh Anh", "Linh", "Nguyễn Hoàng Phương Thảo", "Alex"}) {
                                list.add(new Conversation("item" + list.size(), ConversationType.DIRECT,
                                        name, null, null, "2026-12-17T10:10:00Z"));
                            }
                            return java.util.concurrent.CompletableFuture.completedFuture(list);
                        });
                var view = new DirectConversationListView(ctx, repo, () -> true, row -> fail());
                ref.set(view);
                view.refresh();
                var panel = new LinearLayout(ctx);
                panel.setOrientation(LinearLayout.VERTICAL);
                int pad = ctx.getResources().getDimensionPixelSize(R.dimen.nx_16);
                panel.setPadding(pad, pad, pad, pad);
                for (int label : new int[]{R.string.messaging_attachment_send, R.string.messaging_attachment_browse}) {
                    Button button = new Button(ctx);
                    boolean send = label == R.string.messaging_attachment_send;
                    ChatStyle.action(button, send ? R.drawable.nx_send : R.drawable.nx_clip, send);
                    button.setText(label);
                    panel.addView(button);
                }
                draw(panel, 412, dark, "media_actions");
                assertTrue(panel.getChildAt(0).getHeight() >= 3 * pad - 2);
                var primary = (Button) panel.getChildAt(0);
                checkContrast(primary);
                primary.setEnabled(false);
                checkContrast(primary);
                draw(panel, 412, dark, "media_disabled");
                proposal(ctx, dark, pad);
                var state = new MessageColumn(ctx);
                state.note(ctx.getString(R.string.group_host_denied));
                state.note(ctx.getString(R.string.group_host_no_history));
                draw(state, 412, dark, "status");
            });
            run.waitForIdleSync();
            run.runOnMainSync(() -> {
                var view = ref.get();
                assertEquals(4, ((LinearLayout) view.getChildAt(0)).getChildCount());
                draw(view, 412, dark, "list");
                var wrapper = view.withSearch();
                draw(wrapper, 412, dark, "inbox");
                LinearLayout searchLine = wrapper.findViewById(R.id.quick_search_line);
                var search = (android.widget.EditText) searchLine.getChildAt(0);
                search.setText("nguyen");
                var rows = (LinearLayout) view.getChildAt(0);
                assertEquals(View.GONE, rows.getChildAt(0).getVisibility());
                assertEquals(View.VISIBLE, rows.getChildAt(2).getVisibility());
                draw(wrapper, 412, dark, "search");
                search.setText("absent");
                assertEquals(View.VISIBLE, ((LinearLayout) wrapper).getChildAt(1).getVisibility());
                search.setText("");
                assertEquals(View.VISIBLE, rows.getChildAt(0).getVisibility());
                var picked = new java.util.ArrayList<Integer>();
                var choices = com.nexa.chat.ui.AttachmentChoices.panel(view.getContext(), picked::add);
                draw(choices, 412, dark, "panel");
                for (int i = 0; i < 3; i++) {
                    assertTrue(choices.getChildAt(i).getHeight() >=
                            48 * view.getResources().getDisplayMetrics().density - 2);
                    choices.getChildAt(i).performClick();
                }
                assertEquals(java.util.Arrays.asList(0, 1, 2), picked);
                search.setText("private");
                view.close();
                assertEquals("", search.getText().toString());
                assertEquals(0, rows.getChildCount());
                view.close();
            });
        }
    }

    /** Isolated design review only. No event producer, receiver, API, or runtime model. */
    private void proposal(Context context, boolean vi, int pad) {
        var column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(pad, pad, pad, pad);
        String[] examples = vi ? new String[]{
                "UI LAB   /   CHỈ MINH HỌA",
                "Tất cả      Chưa đọc      Nhóm",
                "●   Minh Anh                                      2\n      Đã gửi một ảnh",
                "     NEXA Studio\n     Bạn: Hẹn gặp cả nhóm nhé!",
                "Trả lời Minh Anh                           ×\nHẹn lúc mấy giờ?",
                "❤️    😆    😮    😢    😡    👍",
                "Trả lời      Sao chép      Dịch",
                "⌖   Vị trí tĩnh   ·   Xem trên bản đồ",
                "▷    ▏▎▍▎▏▍▎▍▏▎▍▍▎▏     0:12"
        } : new String[]{
                "UI LAB   /   TEST ONLY",
                "All          Unread          Groups",
                "●   Minh Anh                                      2\n      Sent a photo",
                "     NEXA Studio\n     You: See everyone there!",
                "Reply to Minh Anh                       ×\nWhat time?",
                "❤️    😆    😮    😢    😡    👍",
                "Reply      Copy      Translate",
                "⌖   Static location   ·   View on map",
                "▷    ▏▎▍▎▏▍▎▍▏▎▍▍▎▏     0:12"
        };
        for (int i = 0; i < examples.length; i++) {
            TextView item = new TextView(context);
            item.setTextAppearance(R.style.NexaBody);
            if (i == 2) item.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            item.setBackgroundResource(i == 4 || i == 1 ? R.drawable.nx_soft : R.drawable.nx_tile);
            item.setPadding(pad, pad, pad, pad);
            item.setText(examples[i]);
            var params = new LinearLayout.LayoutParams(-1, -2);
            params.bottomMargin = pad / 2;
            column.addView(item, params);
        }
        draw(column, 412, vi, "proposal");
    }

    private void checkContrast(Button button) {
        Bitmap surface = Bitmap.createBitmap(button.getWidth(), button.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            button.jumpDrawablesToCurrentState();
            button.draw(new Canvas(surface));
            int bg = surface.getPixel(surface.getWidth() * 9 / 10, surface.getHeight() / 2);
            double ratio = androidx.core.graphics.ColorUtils.calculateContrast(button.getCurrentTextColor(), bg);
            assertTrue("enabled=" + button.isEnabled() + " ratio=" + ratio, ratio >= 4.5);
        } finally {
            surface.recycle();
        }
    }

    private void draw(View root, int width, boolean dark, String name) {
        Context context = root.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int w = Math.round(width * density), h = Math.round(820 * density);
        root.setLayoutDirection(context.getResources().getConfiguration().getLayoutDirection());
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, w, h);
        root.jumpDrawablesToCurrentState();
        assertEquals(w, root.getWidth());
        if (!"yes".equals(InstrumentationRegistry.getArguments().getString("exportLayouts"))) return;
        Bitmap image = Bitmap.createBitmap(width, 820, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        canvas.drawColor(context.getColor(R.color.home_background));
        canvas.scale(width / (float) w, 820f / h);
        root.draw(canvas);
        String file = "preview_" + width + (dark ? "_vi_" : "_en_") + name + ".png";
        try (FileOutputStream stream = context.openFileOutput(file, Context.MODE_PRIVATE)) {
            image.compress(Bitmap.CompressFormat.PNG, 100, stream);
        } catch (java.io.IOException e) { throw new AssertionError(e); }
        finally { image.recycle(); }
    }
}
