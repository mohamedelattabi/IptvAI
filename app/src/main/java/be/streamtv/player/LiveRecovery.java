package be.streamtv.player;

import android.os.Handler;
import android.os.SystemClock;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

/** A bounded live-stream reconnect loop. It never unpauses a user's deliberate pause. */
@androidx.media3.common.util.UnstableApi
final class LiveRecovery implements Player.Listener {
    private static final long POLL=1000, BUFFER_TIMEOUT=25000, STABLE_RESET=45000;
    private static final int MAX_ATTEMPTS=4;
    private final MainActivity host;
    private final ExoPlayer player;
    private final MainActivity.Channel channel;
    private final Handler handler;
    private final Runnable ticker=this::tick;
    private boolean foreground=true, wanted=true, closed=false, exhausted=false;
    private long badSince=-1, nextTry=-1, stableSince=-1;
    private int tries=0;

    LiveRecovery(MainActivity host,ExoPlayer player,MainActivity.Channel channel){
        this.host=host;this.player=player;this.channel=channel;handler=host.handler;
        player.addListener(this);
    }
    void start(){schedule();}
    private boolean current(){return !closed&&!host.isFinishing()&&!host.isDestroyed()&&host.playing&&host.player==player;}
    private void schedule(){handler.removeCallbacks(ticker);if(current()&&foreground)handler.postDelayed(ticker,POLL);}
    void foreground(boolean on){foreground=on;handler.removeCallbacks(ticker);badSince=nextTry=stableSince=-1;if(on&&current())schedule();}
    void close(){closed=true;handler.removeCallbacks(ticker);player.removeListener(this);}
    private void reset(){tries=0;badSince=nextTry=stableSince=-1;exhausted=false;}
    @Override public void onPlayWhenReadyChanged(boolean play,int reason){
        if(!foreground||closed)return;
        if(play){if(!wanted)reset();wanted=true;}
        else if(reason!=Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM){wanted=false;reset();}
    }
    private void tick(){
        if(!current()||!foreground)return;
        try{
            long now=SystemClock.elapsedRealtime();
            // Do not override audio focus, Bluetooth removal, or user/media-key pause.
            if(!wanted||player.getPlaybackSuppressionReason()!=Player.PLAYBACK_SUPPRESSION_REASON_NONE){badSince=nextTry=stableSince=-1;return;}
            if(player.isPlaying()){
                badSince=nextTry=-1;
                if(stableSince<0)stableSince=now;
                if(now-stableSince>=STABLE_RESET){tries=0;exhausted=false;}
                return;
            }
            stableSince=-1;
            int state=player.getPlaybackState();
            boolean failed=state==Player.STATE_ENDED||state==Player.STATE_IDLE||player.getPlayerError()!=null;
            boolean buffering=state==Player.STATE_BUFFERING;
            if(!failed&&!buffering){badSince=nextTry=-1;return;}
            if(badSince<0)badSince=now;
            if(!failed&&now-badSince<BUFFER_TIMEOUT)return;
            if(tries>=MAX_ATTEMPTS){
                if(!exhausted){exhausted=true;host.status.setText("Verbinding onderbroken · kies Herverbinden");host.showControls();}
                return;
            }
            if(nextTry<0){nextTry=now+Math.min(16000,2000L<<tries);host.status.setText("Live TV · opnieuw verbinden…");}
            if(now>=nextTry){tries++;reconnect();}
        }finally{schedule();}
    }
    private void reconnect(){
        if(!current()||!foreground)return;
        badSince=nextTry=stableSince=-1;
        host.status.setText("Live TV · herverbinden "+tries+"/"+MAX_ATTEMPTS);
        // Recreate the media source for a new live connection, not a stale buffered position.
        player.setMediaItem(MediaItem.fromUri(channel.url));player.prepare();player.play();
    }
    void manual(){if(!current()||!foreground)return;wanted=true;reset();tries=1;reconnect();schedule();}
}
