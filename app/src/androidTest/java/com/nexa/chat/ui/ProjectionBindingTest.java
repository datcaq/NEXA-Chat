package com.nexa.chat.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.widget.TextView;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.io.FileOutputStream;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import static org.junit.Assert.*;

/** Real TV2 state with synthetic, explicitly scoped test admissions only. */
public class ProjectionBindingTest {
    private static UUID id() { return UUID.randomUUID(); }
    private final Scope scope = new Scope(id(),id(),id());
    private final UUID direct = id(), group = id(), grant = id(), period = id();
    private final PremiumInboxState state = new PremiumInboxState(scope);
    private Scope current = scope;
    private UUID acceptedGrant = grant, acceptedPeriod = period, clicked;
    private String visibility = "1";
    private final Set<UUID> removed = new HashSet<>();

    private boolean eligible(Summary s) {
        return !removed.contains(s.conversationId()) && visibility.equals(s.visibilityRevision()) &&
                (s.type() == Type.DIRECT ? acceptedGrant.equals(s.directAuthorityId())
                        : acceptedPeriod.equals(s.membershipPeriod()));
    }
    private InboxProjectionBinding bind(LinearLayout root) {
        return new InboxProjectionBinding(root,scope,state,()->current,
                (owner,projection)->scope.equals(owner) && state==projection,this::eligible,value->clicked=value);
    }
    private static Preview preview(String kind, String body, boolean own) {
        return new Preview(id(),"1",own,"Linh",kind,body);
    }
    private Summary row(UUID key, Type type, String title, Preview preview, Integer count, int rev, int minute) {
        return new Summary(key,type,title,"untrusted-ref",Instant.parse("2026-12-17T08:00:00Z").plusSeconds(60L*minute),
                Integer.toString(rev),visibility,type==Type.DIRECT?acceptedGrant:null,
                type==Type.GROUP?acceptedPeriod:null,preview,count,count==null?null:"0");
    }
    private Summary one(int rev) {
        return row(direct,Type.DIRECT,null,preview("TEXT","private",false),3,rev,8);
    }
    private static void ui(Runnable work) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(work);
    }
    private static LinearLayout list(Context c) {
        var root=new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        return root;
    }
    private static Context theme(boolean vi, boolean dark, int width, int scale) {
        var app=InstrumentationRegistry.getInstrumentation().getTargetContext();
        var cfg=new Configuration(app.getResources().getConfiguration());
        cfg.setLocale(Locale.forLanguageTag(vi?"vi":"en"));
        cfg.uiMode=(cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (dark?Configuration.UI_MODE_NIGHT_YES:Configuration.UI_MODE_NIGHT_NO);
        cfg.screenWidthDp=width;
        cfg.fontScale=scale/10f;
        return new ContextThemeWrapper(app.createConfigurationContext(cfg), R.style.Theme_NEXAChat);
    }
    private static InboxRow item(LinearLayout list,int index) { return (InboxRow) list.getChildAt(index); }
    private static void cleared(InboxRow row) {
        assertNull(row.getContentDescription());
        assertNull(row.getTag());
        assertEquals(0,row.length());
        assertFalse(row.hasOnClickListeners());
        for (var icon:row.getCompoundDrawables()) assertNull(icon);
    }

    @Test public void snapshotDeltaAndFilter() {
        ui(()->{
            var root=list(theme(false,false,412,10));
            var renderer=bind(root);
            var g=row(group,Type.GROUP,null,null,null,1,10);
            assertTrue(state.snapshot(scope,"1",List.of(one(1),g)));
            renderer.prepare(Filter.ALL).run();
            assertEquals(2,root.getChildCount());
            assertEquals("NEXA group",item(root,0).getText().toString());
            var old=item(root,1);
            assertTrue(old.getText().toString().contains("private"));
            assertFalse(old.getText().toString().contains("Linh"));
            UUID event=id();
            var next=row(direct,Type.DIRECT,"Mai",null,0,2,12);
            assertEquals(Update.APPLIED,state.delta(scope,event,"1","2",next));
            assertEquals(Update.DUPLICATE,state.delta(scope,event,"1","2",next));
            assertEquals(Update.STALE,state.delta(scope,id(),"2","3",one(1)));
            renderer.prepare(Filter.ALL).run();
            cleared(old);
            assertEquals("Mai",item(root,0).getText().toString());
            assertFalse(item(root,0).getContentDescription().toString().contains("unread"));
            renderer.prepare(Filter.UNREAD).run();
            assertEquals(0,root.getChildCount());
            renderer.prepare(Filter.GROUP).run();
            assertEquals(1,root.getChildCount());
            item(root,0).performClick();
            assertEquals(group,clicked);
            state.snapshot(scope,"3",List.of(one(3)));
            renderer.prepare(Filter.ALL).run();
            assertEquals(1,root.getChildCount());
            assertTrue(item(root,0).getText().toString().startsWith("NEXA user"));
            renderer.close();
        });
    }

    @Test public void temporaryWorkSurvivesBindingButNotRetirementOrRegrant() {
        ui(() -> {
            var root = list(theme(false, false, 412, 10));
            var renderer = bind(root);
            var marks = new HashSet<String>();
            marks.add(QuickData.workKey(scope.account(), direct, grant));
            marks.add(QuickData.workKey(scope.account(), group, period));
            renderer.bindWork(marks, () -> {});
            state.snapshot(scope, "1", List.of(one(1),
                    row(group, Type.GROUP, "Group", null, null, 1, 7)));
            renderer.prepare(Filter.ALL).run();
            assertEquals(2, root.getChildCount());
            var old = item(root, 0);
            for (int i = 0; i < 2; i++) {
                assertTrue(item(root, i).isLongClickable());
                assertEquals(Boolean.TRUE, item(root, i).getTag(R.id.quick_work_mark));
            }
            acceptedGrant = id();
            acceptedPeriod = id();
            state.snapshot(scope, "2", List.of(one(2),
                    row(group, Type.GROUP, "Group", null, null, 2, 7)));
            renderer.prepare(Filter.ALL).run();
            assertFalse(old.isLongClickable());
            assertEquals(2, root.getChildCount());
            for (int i = 0; i < 2; i++) {
                assertTrue(item(root, i).isLongClickable());
                assertEquals(Boolean.FALSE, item(root, i).getTag(R.id.quick_work_mark));
            }
            renderer.close();
        });
    }

    @Test public void invalidateClosesGenerationEvenWithNewSnapshot() {
        ui(()->{
            var root=list(theme(false,true,412,10));
            var renderer=bind(root);
            state.snapshot(scope,"1",List.of(one(1)));
            renderer.prepare(Filter.ALL).run();
            var old=item(root,0);
            var stale=renderer.prepare(Filter.ALL);
            assertEquals(Update.INVALIDATED,state.delta(scope,id(),"8","9",one(2)));
            assertFalse(state.valid());
            renderer.prepare(Filter.ALL).run();
            cleared(old);
            renderer.close();
            renderer.close();
            state.snapshot(scope,"10",List.of(one(3)));
            var fresh=bind(root);
            fresh.prepare(Filter.GROUP).run();
            stale.run();
            assertEquals(0,root.getChildCount());
            fresh.close();
        });
    }

    @Test public void foreignAccountEpochSidOrReducerRejected() {
        ui(()->{
            var root=list(theme(true,true,412,10));
            state.snapshot(scope,"1",List.of(one(1)));
            for(Scope other:List.of(new Scope(id(),scope.epoch(),scope.sessionId()),
                    new Scope(scope.account(),id(),scope.sessionId()),new Scope(scope.account(),scope.epoch(),id()))) {
                current=scope;
                var renderer=bind(root);
                renderer.prepare(Filter.ALL).run();
                var old=item(root,0);
                current=other;
                old.performClick();
                assertNull(clicked);
                cleared(old);
                renderer.prepare(Filter.ALL).run();
                assertEquals(0,root.getChildCount());
                renderer.close();
            }
            current=scope;
            var wrong=new InboxProjectionBinding(root,scope,state,()->current,(s,p)->false,this::eligible,x->fail());
            wrong.prepare(Filter.ALL).run();
            assertEquals(0,root.getChildCount());
            wrong.close();
        });
    }

    @Test public void grantRetirementAndRejoin() {
        ui(()->{
            for (Type type:Type.values()) {
                var root=list(theme(false,false,360,13));
                var renderer=bind(root);
                UUID key=type==Type.GROUP?group:direct;
                var old=row(key,type,null,preview("TEXT","private",false),1,1,0);
                state.snapshot(scope,"1",List.of(old));
                renderer.prepare(Filter.ALL).run();
                var before=item(root,0);
                if (type==Type.GROUP) acceptedPeriod=id(); else acceptedGrant=id();
                renderer.prepare(Filter.ALL).run();
                cleared(before);
                assertEquals(0,root.getChildCount());
                var fresh=row(key,type,"New",null,null,2,1);
                assertEquals(Update.INVALIDATED,state.delta(scope,id(),"1","2",fresh));
                renderer.close();
                var joined=bind(root);
                state.snapshot(scope,"3",List.of(fresh));
                joined.prepare(Filter.ALL).run();
                String stamp = InboxFormat.timestamp(fresh.visibleUpdatedAt().toString(),
                        java.time.Clock.systemDefaultZone(),root.getResources().getConfiguration().getLocales().get(0),
                        root.getContext().getString(R.string.inbox_yesterday));
                assertEquals("New\n" + stamp,item(root,0).getText().toString());
                assertFalse(item(root,0).getContentDescription().toString().contains("private"));
                visibility="2";
                joined.prepare(Filter.ALL).run();
                assertEquals(0,root.getChildCount());
                visibility="1";
                removed.add(key);
                joined.prepare(Filter.ALL).run();
                assertEquals(0,root.getChildCount());
                joined.close();
            }
        });
    }

    @Test public void recreationRetiresOldViews() {
        var old=new AtomicReference<InboxRow>();
        var late=new AtomicReference<Runnable>();
        try(var scenario=ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(host->{
                var root=list(host);
                host.addContentView(root,new LinearLayout.LayoutParams(-1,-2));
                state.snapshot(scope,"1",List.of(one(1)));
                var renderer=bind(root);
                renderer.prepare(Filter.ALL).run();
                old.set(item(root,0));
                late.set(renderer.prepare(Filter.ALL));
            });
            scenario.recreate();
            scenario.onActivity(host->{
                cleared(old.get());
                late.get().run();
                cleared(old.get());
                var fresh=list(host);
                host.addContentView(fresh,new LinearLayout.LayoutParams(-1,-2));
                var renderer=bind(fresh);
                renderer.prepare(Filter.ALL).run();
                assertEquals(1,fresh.getChildCount());
                renderer.close();
            });
        }
    }

    @Test public void sameRevisionReplacementCannotUseStaleClickOrQueuedFilter() {
        ui(() -> {
            var root = list(theme(true, false, 412, 10));
            var renderer = bind(root);
            state.snapshot(scope, "1", List.of(one(1)));
            renderer.prepare(Filter.ALL).run();
            var stale = item(root, 0);
            state.snapshot(scope, "1", List.of(row(direct, Type.DIRECT, "Replacement", null, null, 1, 5)));
            stale.performClick();
            assertNull(clicked);
            cleared(stale);
            var delayed = renderer.prepare(Filter.UNREAD);
            renderer.prepare(Filter.ALL).run();
            delayed.run();
            assertEquals(1, root.getChildCount());
            assertEquals("Replacement", item(root, 0).getText().toString());
            state.invalidate();
            renderer.close();
            assertEquals(0, root.getChildCount());
        });
    }

    @Test public void officialProjectionGallery() {
        for(boolean vi:new boolean[]{false,true}) for(boolean dark:new boolean[]{false,true})
            for(int width:new int[]{320,412}) ui(()->{
                var c=theme(vi,dark,width,width==320?20:10);
                var page=list(c);
                var title=new TextView(c);
                title.setTextAppearance(R.style.NexaTitle);
                title.setText(R.string.home_messages);
                int gap=c.getResources().getDimensionPixelSize(R.dimen.nx_16);
                title.setPadding(gap,gap,gap,gap/2);
                page.addView(title);
                var tabs=new RadioGroup(c);
                tabs.setOrientation(width==320?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
                page.addView(tabs);
                var root=list(c);
                page.addView(root);
                var renderer=bind(root);
                assertTrue(state.snapshot(scope,"1",List.of(
                        row(group,Type.GROUP,null,preview("IMAGE","hidden",false),103,1,10),
                        row(direct,Type.DIRECT,null,preview("TEXT",vi?"Hẹn bạn lúc 5 giờ!":"See you at five!",true),2,1,11),
                        row(id(),Type.DIRECT,"Alex",preview("FILE","hidden",false),0,1,8),
                        row(id(),Type.GROUP,"Studio",preview("VIDEO","hidden",true),null,1,7),
                        row(id(),Type.DIRECT,"Mai",null,null,1,6),
                        row(id(),Type.GROUP,"NEXA Design",preview("TEXT",vi?"Xin chào 🌿":"Welcome 🌿",false),1,1,4),
                        row(id(),Type.DIRECT,"An",preview("OTHER","hidden",false),0,1,1))));
                for(Filter filter:Filter.values()) {
                    var tab=new RadioButton(c);
                    tab.setId(View.generateViewId());
                    tab.setButtonDrawable((android.graphics.drawable.Drawable)null);
                    tab.setText(filter==Filter.ALL?R.string.projection_all:
                            filter==Filter.UNREAD?R.string.projection_unread:R.string.projection_groups);
                    tab.setTextColor(c.getColorStateList(R.color.home_nav_item));
                    tab.setGravity(android.view.Gravity.CENTER);
                    tab.setBackgroundResource(R.drawable.nx_tab);
                    tab.setMinHeight(3*gap);
                    tabs.addView(tab,width==320?new RadioGroup.LayoutParams(-1,-2):new RadioGroup.LayoutParams(0,-2,1));
                    tab.setOnCheckedChangeListener((button,on)->{if(on)renderer.prepare(filter).run();});
                }
                for (Filter filter : Filter.values()) {
                    tabs.getChildAt(filter.ordinal()).performClick();
                    assertEquals(filter==Filter.ALL?7:3,root.getChildCount());
                    if (filter==Filter.ALL) {
                        String first=item(root,0).getText().toString();
                        assertTrue(first.startsWith(vi?"Người dùng NEXA":"NEXA user"));
                        assertTrue(first.contains(vi?"Bạn: ":"You: "));
                        assertTrue(item(root,1).getText().toString().startsWith(vi?"Nhóm NEXA":"NEXA group"));
                        assertTrue(item(root,1).getText().toString().contains("Linh: "));
                        assertTrue(item(root,2).getText().toString().contains(c.getString(R.string.projection_file)));
                        assertTrue(item(root,3).getText().toString().contains(c.getString(R.string.inbox_video)));
                        assertEquals("Mai",item(root,4).getText().toString().split("\n")[0]);
                        assertEquals("An",item(root,6).getText().toString().split("\n")[0]);
                        assertFalse(item(root,3).getContentDescription().toString().contains("Linh"));
                        assertTrue(item(root,1).getContentDescription().toString().contains("103"));
                        for(int i=0;i<7;i++) {
                            var entry=item(root,i);
                            assertNotNull(entry.getCompoundDrawablesRelative()[0]);
                            assertFalse(entry.getContentDescription().toString().contains("hidden"));
                            if(i<4) {
                                CharSequence text=entry.getText();
                                boolean bold=text instanceof Spanned && ((Spanned)text).getSpans(0,text.length(),StyleSpan.class).length>0;
                                assertEquals(i<2,bold);
                            }
                        }
                    }
                    draw(page,width,"binding_"+width+(vi?"_vi":"_en")+(dark?"_dark_":"_light_")+filter.name());
                }
                renderer.close();
            });
    }

    private static void draw(View page,int width,String name) {
        Context c=page.getContext();
        int w=Math.round(width*c.getResources().getDisplayMetrics().density);
        page.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        page.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        page.layout(0,0,w,page.getMeasuredHeight());
        page.jumpDrawablesToCurrentState();
        assertEquals(w,page.getWidth());
        if(!"yes".equals(InstrumentationRegistry.getArguments().getString("exportLayouts"))) return;
        var image=Bitmap.createBitmap(width,Math.round(page.getHeight()*width/(float)w),Bitmap.Config.ARGB_8888);
        try(var out=new FileOutputStream(c.getFileStreamPath(name+".png"))) {
            var canvas=new Canvas(image);
            canvas.drawColor(c.getColor(R.color.home_surface));
            canvas.scale(width/(float)w,width/(float)w);
            page.draw(canvas);
            image.compress(Bitmap.CompressFormat.PNG,100,out);
        } catch(java.io.IOException e) {throw new AssertionError(e);}
        finally {image.recycle();}
    }
}
