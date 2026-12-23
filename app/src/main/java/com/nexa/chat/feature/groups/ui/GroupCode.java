package com.nexa.chat.feature.groups.ui;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.widget.*;
import android.view.*;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.v4.*;
import java.time.Instant;
import java.util.UUID;
import java.util.function.BooleanSupplier;

final class GroupCode {
    private final AlertDialog window;
    private final ImageView image;
    private final TextView time;
    private final UUID group, invitation, period;
    private final PrivateProjection api;
    private final BooleanSupplier live;
    private final Runnable refresh;
    private UUID operation;
    private String opaque;
    private Instant expiry;
    private int version;
    private boolean revoke;

    GroupCode(GroupsActivity host, ProjectionHost owner, UUID group, UUID invitation,
              UUID period, BooleanSupplier live, Runnable refresh) {
        this.group=group;
        this.invitation=invitation;
        this.period=period;
        this.live=()->owner.live() && live.getAsBoolean();
        this.refresh=refresh;
        var panel=new LinearLayout(host);
        panel.setOrientation(LinearLayout.VERTICAL);
        image=new ImageView(host);
        image.setSaveEnabled(false);
        image.setContentDescription(host.getString(R.string.v4_qr));
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        time=new TextView(host);
        time.setGravity(Gravity.CENTER);
        int height=Math.min(host.getResources().getDisplayMetrics().heightPixels/2,
                (int)(300*host.getResources().getDisplayMetrics().density));
        panel.addView(image,-1,height);
        panel.addView(time);
        window=new AlertDialog.Builder(host).setTitle(R.string.v4_qr).setView(panel)
                .setPositiveButton(R.string.messaging_reload,null)
                .setNegativeButton(android.R.string.cancel,null)
                .setNeutralButton(R.string.group_qr_revoke,null).create();
        window.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        api=owner.attach(this::current,()->{version++;image.setImageDrawable(null);time.setText("");},
                this::error);
        window.setOnDismissListener(d->{api.close();opaque=null;operation=null;});
    }

    boolean current(){return window.isShowing() && live.getAsBoolean();}
    void dismiss(){window.dismiss();}
    void show(){
        window.show();
        window.getButton(-1).setOnClickListener(v->send());
        window.getButton(-3).setOnClickListener(v->{revoke=true;send();});
        send();
    }
    private void error(int status){
        if(!current()){dismiss();return;}
        if(status==0 || status==503 || status==429){
            time.setText(R.string.quick_unavailable);
            window.getButton(-1).setText(R.string.groups_retry);
            window.getButton(-1).setEnabled(true);
            return;
        }
        dismiss();
        if(status==409 || status==404) refresh.run();
        Toast.makeText(image.getContext(),R.string.quick_unavailable,Toast.LENGTH_LONG).show();
    }
    private void send(){
        if(!current()){dismiss();return;}
        window.getButton(-1).setEnabled(false);
        window.getButton(-3).setEnabled(false);
        if(revoke){api.revoke(group,invitation,period,opaque,this::dismiss);return;}
        if(operation==null) operation=UUID.randomUUID();
        api.issueOrRefresh(group,invitation,period,operation,opaque,this::display);
    }
    private void display(String value,Instant until){
        opaque=value;
        expiry=until;
        operation=null;
        int ticket=version;
        tick(ticket);
        if(!current()) return;
        new Thread(()->{
            try {
                var matrix=new QRCodeWriter().encode(value,BarcodeFormat.QR_CODE,512,512);
                var bitmap=Bitmap.createBitmap(512,512,Bitmap.Config.RGB_565);
                int[] row=new int[512];
                for(int y=0;y<512;y++){
                    for(int x=0;x<512;x++) row[x]=matrix.get(x,y)?0xff000000:0xffffffff;
                    bitmap.setPixels(row,0,512,0,y,512,1);
                }
                matrix.clear();
                image.post(()->{
                    if(ticket!=version || !current() || !expiry.isAfter(Instant.now()))return;
                    image.setImageBitmap(bitmap);
                    window.getButton(-1).setText(R.string.messaging_reload);
                    window.getButton(-1).setEnabled(true);
                    window.getButton(-3).setEnabled(true);
                });
            } catch(Exception failure){image.post(()->{if(ticket==version)dismiss();});}
        },"group-qr-display").start();
    }
    private void tick(int ticket){
        if(ticket!=version)return;
        long left=expiry.toEpochMilli()-System.currentTimeMillis();
        if(!current() || left<=0){dismiss();return;}
        time.setText(android.text.format.DateUtils.formatElapsedTime((left+999)/1000));
        time.postDelayed(()->tick(ticket),Math.min(1000,left));
    }
}
