package com.nexa.chat.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.*;
import android.view.View;
import android.widget.*;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.core.graphics.ColorUtils;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.realtime.DirectConversationListView;
import com.nexa.chat.feature.messaging.repository.ConversationRepository;
import com.nexa.chat.feature.messaging.model.Conversation;
import com.nexa.chat.feature.messaging.model.ConversationType;
import java.io.FileOutputStream;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.*;
import org.junit.Test;
import static org.junit.Assert.*;

/** Offline-only future slot gallery. No wire or domain model. */
public class InboxV31Test {
    private static Context theme(int width, int scale, boolean vi, boolean dark) {
        var app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var cfg = new Configuration(app.getResources().getConfiguration());
        cfg.uiMode = (cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        cfg.setLocale(Locale.forLanguageTag(vi ? "vi" : "en"));
        cfg.screenWidthDp = width;
        cfg.fontScale = scale / 10f;
        return new ContextThemeWrapper(app.createConfigurationContext(cfg), R.style.Theme_NEXAChat);
    }

    private static int dp(Context c, int value) {
        return Math.round(c.getResources().getDisplayMetrics().density * value);
    }

    private void export(View root, int width, String label) {
        var ctx = root.getContext();
        int w = dp(ctx, width);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(dp(ctx, 2400), View.MeasureSpec.AT_MOST));
        root.layout(0, 0, w, root.getMeasuredHeight());
        root.jumpDrawablesToCurrentState();
        assertEquals(w, root.getWidth());
        check(root);
        if (!"yes".equals(InstrumentationRegistry.getArguments().getString("exportLayouts"))) return;
        Bitmap b = Bitmap.createBitmap(width, Math.round(root.getHeight()*width/(float)w), Bitmap.Config.ARGB_8888);
        try (var stream = ctx.openFileOutput("v31_" + label + ".png", 0)) {
            Canvas canvas = new Canvas(b);
            canvas.drawColor(ctx.getColor(R.color.home_surface));
            canvas.scale(width/(float)w, width/(float)w);
            root.draw(canvas);
            b.compress(Bitmap.CompressFormat.PNG, 100, stream);
        } catch (java.io.IOException e) { throw new AssertionError(e); }
        finally { b.recycle(); }
    }

    private void check(View v) {
        if (v.getVisibility()!=View.VISIBLE) return;
        if (v instanceof EditText) {
            EditText search = (EditText)v;
            assertTrue(search.getPaint().measureText(search.getHint().toString())
                    <= search.getWidth()-search.getCompoundPaddingLeft()-search.getCompoundPaddingRight());
        }
        if (v instanceof InboxRow) {
            InboxRow row = (InboxRow)v;
            assertTrue(row.getHeight() >= dp(v.getContext(),48));
            assertTrue(row.getWidth() - row.getCompoundPaddingLeft() - row.getCompoundPaddingRight() > dp(v.getContext(),76));
            assertNotNull(row.getLayout());
            assertTrue(row.getLayout().getLineCount() <= row.getMaxLines());
            assertTrue(row.getLayout().getHeight() <= row.getHeight());
        }
        if (v instanceof android.view.ViewGroup) {
            var parent = (android.view.ViewGroup)v;
            for (int i=0; i<parent.getChildCount(); i++) check(parent.getChildAt(i));
        }
    }

    @Test public void layoutMatrix() {
        var runner = InstrumentationRegistry.getInstrumentation();
        for (int width : new int[]{320,360,412,600}) for (int scale : new int[]{10,13,20})
            for (boolean vi : new boolean[]{false,true}) for (boolean dark : new boolean[]{false,true}) {
                runner.runOnMainSync(() -> {
                    var c = theme(width,scale,vi,dark);
                    for (int ink : new int[]{R.color.home_text,R.color.home_secondary,R.color.home_accent})
                        assertTrue(ColorUtils.calculateContrast(c.getColor(ink),c.getColor(R.color.home_surface)) >= 4.5);
                    assertTrue(ColorUtils.calculateContrast(c.getColor(R.color.white),c.getColor(R.color.nx_primary)) >= 4.5);
                    var list = new LinearLayout(c);
                    list.setOrientation(LinearLayout.VERTICAL);
                    var title = new TextView(c);
                    title.setTextAppearance(R.style.NexaTitle);
                    title.setText(R.string.home_messages);
                    title.setPadding(dp(c,16),dp(c,16),0,dp(c,8));
                    list.addView(title);
                    android.view.LayoutInflater.from(c).inflate(R.layout.inbox_search,list,true);
                    InboxRow.adaptSearch((EditText)list.getChildAt(1));
                    var tabs = new RadioGroup(c);
                    boolean stack = scale >= 20 || (width<=360 && scale>=13);
                    tabs.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
                    tabs.setPadding(dp(c,12),0,dp(c,12),0);
                    var labels = vi ? new String[]{"Tất cả","Chưa đọc","Nhóm"} : new String[]{"All","Unread","Groups"};
                    for (int i=0; i<3; i++) {
                        var tab = new RadioButton(c);
                        tab.setId(View.generateViewId());
                        tab.setButtonDrawable((android.graphics.drawable.Drawable)null);
                        tab.setText(labels[i]);
                        tab.setGravity(android.view.Gravity.CENTER);
                        tab.setMinHeight(dp(c,48));
                        tab.setTextSize(14);
                        tab.setBackgroundResource(R.drawable.nx_tab);
                        tab.setTextColor(c.getColorStateList(R.color.home_nav_item));
                        tabs.addView(tab,stack ? new RadioGroup.LayoutParams(-1,-2) : new RadioGroup.LayoutParams(0,-2,1));
                    }
                    list.addView(tabs);
                    String[] names={"Minh Anh","NEXA Studio","Quốc Đạt","Linh 🌿","Design Lab","Nguyễn Hoàng Phương Thảo • Interface Design 2026","Mai","Alex","An"};
                    String[] lines=vi ? new String[]{"Hẹn bạn lúc 5 giờ nhé!","Đã gửi một ảnh","Đã gửi video","Tài liệu PDF","Hẹn cả nhóm vào sáng mai ☕","Cảm ơn mọi người!\nHẹn gặp lại trong buổi giới thiệu sản phẩm hôm nay.","Tin nhắn thoại","Vị trí",null}
                            : new String[]{"See you at five!","Sent a photo","Sent a video","PDF document","See everyone tomorrow ☕","Thank you all!\nSee you at the presentation this afternoon.","Voice message","Location",null};
                    int[] icons={0,R.drawable.nx_photo,R.drawable.nx_video,R.drawable.nx_pdf,0,0,R.drawable.nx_voice,R.drawable.nx_location,0};
                    Integer[] counts={3,128,0,null,1,0,null,0,null};
                    String[] times={"10:42","10:28","09:30","08:15",c.getString(R.string.inbox_yesterday),"12/12","08/12","05/12","01/12/2025"};
                    int start=list.getChildCount();
                    for (int i=0; i<names.length; i++) {
                        var row=new InboxRow(c);
                        android.graphics.drawable.Drawable avatar=null;
                        if (i==1) {
                            var bg=new android.graphics.drawable.GradientDrawable();
                            bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                            bg.setColor(c.getColor(R.color.home_accent_container));
                            var layers=new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                                    bg,c.getDrawable(R.drawable.ic_home_groups).mutate()});
                            int inset=dp(c,11);
                            layers.setLayerInset(1,inset,inset,inset,inset);
                            avatar=layers;
                        }
                        if (avatar!=null) avatar.setBounds(0,0,dp(c,48),dp(c,48));
                        row.bind(() -> true,names[i],times[i],InboxLabels.preview(lines[i],i==2,c.getString(R.string.inbox_own),
                                i==4 ? "An" : null),counts[i],avatar,icons[i],() -> {});
                        list.addView(row);
                    }
                    tabs.setOnCheckedChangeListener((group,id) -> {
                        int filter=group.indexOfChild(group.findViewById(id));
                        for (int i=0;i<names.length;i++) {
                            boolean show=filter==0 || (filter==1 && counts[i]!=null && counts[i]>0) || (filter==2 && (i==1 || i==4));
                            list.getChildAt(start+i).setVisibility(show ? View.VISIBLE : View.GONE);
                        }
                    });
                    String key=width+"_"+scale+(vi?"_vi":"_en")+(dark?"_dark":"_light");
                    for(int i=0;i<3;i++) {
                        tabs.check(tabs.getChildAt(i).getId());
                        if (i==0 || (width==412 && scale==10)) export(list,width,key+"_"+i);
                        if (i>0) assertEquals(View.GONE,list.getChildAt(start+3).getVisibility());
                    }
                });
            }
    }

    @Test public void retiredOrReplacedRowsLosePreviewAndAction() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            var c=theme(320,20,true,true);
            var row=new InboxRow(c);
            var active=new AtomicBoolean(true);
            var calls=new AtomicInteger();
            new LinearLayout(c).addView(row);
            row.bind(active::get,"A","08:00","private",4,null,R.drawable.nx_pdf,calls::incrementAndGet);
            assertTrue(row.getContentDescription().toString().contains("private"));
            active.set(false);
            row.performClick();
            assertEquals(0,calls.get());
            assertEquals(View.GONE,row.getVisibility());
            assertNull(row.getTag());
            assertNull(row.getContentDescription());
            assertEquals(0,row.length());
            for (var glyph : row.getCompoundDrawables()) assertNull(glyph);
            row.direct(() -> true,"B","",calls::incrementAndGet);
            row.bind(active::get,"A","08:00","private",4,null,0,calls::incrementAndGet);
            assertEquals("B",row.getText().toString());
            row.performClick();
            assertEquals(1,calls.get());
            row.retire();
            row.retire();
            assertFalse(row.hasOnClickListeners());
        });
    }

    @Test public void realStatesAndRetry() {
        var runner=InstrumentationRegistry.getInstrumentation();
        for (boolean dark : new boolean[]{false,true}) {
            var result=new AtomicReference<>(new CompletableFuture<List<Conversation>>());
            var calls=new AtomicInteger();
            var view=new AtomicReference<DirectConversationListView>();
            String prefix=dark?"dark_":"light_";
            runner.runOnMainSync(() -> {
                var c=theme(412,10,dark,dark);
                var repo=(ConversationRepository)Proxy.newProxyInstance(ConversationRepository.class.getClassLoader(),
                        new Class<?>[]{ConversationRepository.class},(proxy,method,args)->{
                            assertEquals("listConversations",method.getName());
                            calls.incrementAndGet();
                            return result.get();
                        });
                view.set(new DirectConversationListView(c,repo,()->true,row->fail()));
                view.get().refresh();
                export(view.get(),412,prefix+"loading");
            });
            result.get().completeExceptionally(new java.io.IOException());
            runner.waitForIdleSync();
            runner.runOnMainSync(() -> {
                var panel=(LinearLayout)view.get().getChildAt(0);
                assertEquals(2,panel.getChildCount());
                export(view.get(),412,prefix+"error");
                result.set(new CompletableFuture<>());
                panel.getChildAt(1).performClick();
                assertEquals(2,calls.get());
            });
            result.get().complete(Collections.emptyList());
            runner.waitForIdleSync();
            runner.runOnMainSync(() -> {
                var panel=(LinearLayout)view.get().getChildAt(0);
                assertEquals(1,panel.getChildCount());
                assertEquals(view.get().getContext().getString(R.string.messaging_direct_list_empty),
                        ((TextView)panel.getChildAt(0)).getText().toString());
                export(view.get(),412,prefix+"empty");
                view.get().close();
            });
        }
    }
}
