package com.nexa.chat.feature.messaging.inbox;

import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.media.*;
import android.text.format.DateUtils;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import com.google.gson.JsonObject;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.advanced.ServingMessages;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

/** One in-memory PCM playback owner. Every asynchronous result is bound to a specific attached row. */
final class InlineVoice {
    private final AppCompatActivity host;
    private final Executor worker;
    private final ServingMessages api;
    private final BooleanSupplier active;
    private final Runnable stopPreview;
    private AudioTrack track;
    private Row row;
    private int ticket;
    private final Runnable tick=this::position;

    InlineVoice(AppCompatActivity host,Executor worker,ServingMessages api,BooleanSupplier active,Runnable stopPreview){
        this.host=host;this.worker=worker;this.api=api;this.active=active;this.stopPreview=stopPreview;
    }
    private int dp(int value){return Math.round(value*host.getResources().getDisplayMetrics().density);}
    View view(UUID id,JsonObject info,boolean mine){
        int samples=info.get("samples").getAsInt();
        if(samples<1 || samples>960000 || info.get("bytes").getAsInt()!=44+samples*2)throw new IllegalArgumentException();
        return new Row(id,samples,mine);
    }

    private final class Row extends LinearLayout {
        final UUID id;
        final int samples;
        final ImageButton play;
        final ProgressBar progress;
        final TextView time;
        Row(UUID id,int samples,boolean mine){
            super(host);this.id=id;this.samples=samples;
            setBackgroundResource(mine?R.drawable.nx_out:R.drawable.nx_in);
            setPadding(dp(7),dp(5),dp(12),dp(5));setGravity(Gravity.CENTER_VERTICAL);
            setSaveEnabled(false);setSaveFromParentEnabled(false);
            int ink=host.getColor(mine?R.color.nx_on_primary:R.color.home_text);
            int accent=host.getColor(mine?R.color.nx_on_primary:R.color.home_accent);
            play=new ImageButton(host);
            var shape=new GradientDrawable();shape.setShape(GradientDrawable.OVAL);
            shape.setColor(accent);play.setBackground(shape);
            play.setColorFilter(host.getColor(mine?R.color.nx_primary:R.color.nx_on_primary));
            play.setPadding(dp(11),dp(11),dp(11),dp(11));play.setScaleType(ImageView.ScaleType.FIT_CENTER);
            play.setOnClickListener(v->toggle(this));
            addView(play,new LayoutParams(dp(48),dp(48)));
            var content=new LinearLayout(host);content.setOrientation(VERTICAL);
            content.setPadding(dp(12),0,0,0);
            progress=new ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal);
            progress.setMax(samples);progress.setProgressTintList(ColorStateList.valueOf(accent));
            progress.setProgressBackgroundTintList(ColorStateList.valueOf((accent&0xffffff)|0x50000000));
            content.addView(progress,new LayoutParams(-1,dp(12)));
            time=new TextView(host);time.setTextColor(ink);time.setTextSize(13);
            time.setTextDirection(View.TEXT_DIRECTION_LTR);content.addView(time);
            addView(content,new LayoutParams(0,-2,1));
            playing(false);showPosition(0);
        }
        void playing(boolean playing){
            play.setEnabled(true);
            play.setImageResource(playing?android.R.drawable.ic_media_pause:android.R.drawable.ic_media_play);
            play.setContentDescription(host.getString(playing?R.string.v4_pause:R.string.media_play_audio));
        }
        void showPosition(int samplesPlayed){
            int n=Math.max(0,Math.min(samplesPlayed,samples));
            progress.setProgress(n);
            long duration=(samples+15999L)/16000L;
            time.setText(DateUtils.formatElapsedTime(n==samples ? duration : n/16000L)
                    +" / "+DateUtils.formatElapsedTime(duration));
        }
        boolean valid(){return isAttachedToWindow() && isShown() && hasWindowFocus() && active.getAsBoolean();}
        @Override protected void onDetachedFromWindow(){if(row==this)stop();super.onDetachedFromWindow();}
    }

    private void toggle(Row target){
        if(!target.valid())return;
        try{
            if(target==row && track!=null){
                if(track.getPlayState()==AudioTrack.PLAYSTATE_PLAYING){
                    track.pause();target.removeCallbacks(tick);target.playing(false);
                }else{track.play();target.playing(true);position();}
                return;
            }
            stop();stopPreview.run();
            row=target;int request=++ticket;
            target.play.setEnabled(false);target.time.setText(R.string.chat_loading);
            worker.execute(()->{
                byte[] bytes=null;
                try{bytes=api.audio(target.id);}catch(Exception ignored){}
                byte[] value=bytes;
                host.runOnUiThread(()->{
                    try{
                        if(request!=ticket || row!=target)return;
                        if(!target.valid()){stop();return;}
                        if(value==null || value.length!=44+target.samples*2){error(target);return;}
                        track=new AudioTrack.Builder().setAudioFormat(new AudioFormat.Builder()
                                .setSampleRate(16000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(value.length-44).build();
                        if(track.write(value,44,value.length-44)!=value.length-44){error(target);return;}
                        track.play();target.playing(true);position();
                    }catch(RuntimeException failure){error(target);}
                    finally{if(value!=null)Arrays.fill(value,(byte)0);}
                });
            });
        }catch(RuntimeException unavailable){error(target);}
    }
    private void position(){
        if(row==null || track==null)return;
        if(!row.valid()){stop();return;}
        try{
            int frames=track.getPlaybackHeadPosition();
            row.showPosition(frames);
            if(frames>=row.samples || track.getPlayState()==AudioTrack.PLAYSTATE_STOPPED){
                var completed=row;stop();completed.showPosition(completed.samples);
            }else row.postDelayed(tick,120);
        }catch(RuntimeException unavailable){error(row);}
    }
    private void error(Row target){
        stop();
        if(target!=null)target.time.setText(R.string.messaging_retry);
    }
    void stop(){
        ticket++;
        if(row!=null){row.removeCallbacks(tick);row.playing(false);row.showPosition(0);row=null;}
        if(track!=null){track.release();track=null;}
    }
}
