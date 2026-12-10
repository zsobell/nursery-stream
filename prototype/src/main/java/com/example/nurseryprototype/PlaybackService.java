package com.example.nurseryprototype;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.app.KeyguardManager;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.SurfaceView;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.rtsp.RtspMediaSource;

import java.util.LinkedHashSet;
import java.util.Set;

public final class PlaybackService extends Service {
    static final String ACTION_PLAY = "com.example.nurseryprototype.PLAY";
    static final String ACTION_STOP = "com.example.nurseryprototype.STOP";
    static final String EXTRA_URL = "url";
    static final String LOCKED_AUDIO = "locked_audio";
    private static final String CHANNEL = "stream";
    static final String ALERT_CHANNEL = "connection_loss";
    private static final int ALERT_ID = 2;
    private static final long STALL_MS = 6_000;
    private static final long OFFLINE_MS = 15_000;

    enum Connection {
        STOPPED("Stopped"), CONNECTING("Connecting"), LIVE("Live"),
        RECONNECTING("Reconnecting"), OFFLINE("Offline");

        final String label;
        Connection(String label) { this.label = label; }
    }

    interface StatusListener { void onStatus(Connection state, String detail); }
    final class LocalBinder extends Binder { PlaybackService service() { return PlaybackService.this; } }

    private final LocalBinder binder = new LocalBinder();
    private final Set<StatusListener> listeners = new LinkedHashSet<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LiveLatency liveLatency = new LiveLatency();
    private ExoPlayer player;
    private StreamVideoView video;
    private PowerManager.WakeLock monitorWakeLock;
    private boolean requested;
    private boolean talking;
    private Connection status = Connection.STOPPED;
    private String detail = "";
    private String streamUrl;
    private long outageSince;
    private long attemptSince;
    private long audioProgress;
    private long videoProgress;
    private long videoWatchSince;
    private long nextLatencyReport;
    private boolean checkVideo;
    private boolean retryPending;
    private DecoderCounters lastAudioCounters;
    private DecoderCounters lastVideoCounters;
    private int lastAudioCount;
    private int lastVideoCount;
    private final BroadcastReceiver screenState = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            updateListenVolume();
        }
    };
    private final Runnable retry = () -> {
        retryPending = false;
        if (requested) openStream();
    };
    private int samplesRemaining;
    private final Runnable samplePlayback = new Runnable() {
        @Override public void run() {
            if (!requested || samplesRemaining-- <= 0) return;
            Log.i("NurseryStream", "positionMs=" + player.getCurrentPosition()
                    + " state=" + player.getPlaybackState()
                    + " video " + counters(player.getVideoDecoderCounters())
                    + " audio " + counters(player.getAudioDecoderCounters()));
            handler.postDelayed(this, 1_000);
        }
    };

    private final Runnable monitor = new Runnable() {
        @Override public void run() {
            if (!requested) return;
            checkPlayback();
            handler.postDelayed(this, 1_000);
        }
    };

    private void checkPlayback() {
        long now = SystemClock.elapsedRealtime();
        long queuedMs = player.getTotalBufferedDuration();
        if (now >= nextLatencyReport) {
            nextLatencyReport = now + 30_000;
            Log.i("NurseryStream", "Playback timing state=" + player.getPlaybackState()
                    + " positionMs=" + player.getCurrentPosition()
                    + " queuedMs=" + queuedMs + " speed=" + player.getPlaybackParameters().speed);
        }
        boolean hasAudio = player.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_AUDIO);
        boolean hasVideo = player.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_VIDEO);
        boolean videoVisible = video != null && video.surface.getHolder().getSurface().isValid()
                && video.isShown() && video.getWindowVisibility() == SurfaceView.VISIBLE
                && getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
        boolean watchVideo = hasVideo && videoVisible;
        if (!checkVideo && watchVideo) {
            videoProgress = 0;
            videoWatchSince = now;
        }
        checkVideo = watchVideo;
        DecoderCounters audio = player.getAudioDecoderCounters();
        DecoderCounters picture = player.getVideoDecoderCounters();
        int audioCount = outputCount(audio);
        int videoCount = outputCount(picture);
        if (hasAudio && audioCount > (audio == lastAudioCounters ? lastAudioCount : 0)) audioProgress = now;
        if (watchVideo && videoCount > (picture == lastVideoCounters ? lastVideoCount : 0)) videoProgress = now;
        lastAudioCounters = audio;
        lastVideoCounters = picture;
        lastAudioCount = audioCount;
        lastVideoCount = videoCount;

        boolean ready = player.getPlaybackState() == Player.STATE_READY;
        // Without an attached picture or audio track a video-only stream can only report player state.
        boolean receiving = ready && (hasAudio || hasVideo)
                && (!hasAudio || isRecent(audioProgress, now))
                && (!watchVideo || isRecent(videoProgress, now));
        boolean liveFeed = player.isCurrentMediaItemLive() || player.getDuration() == C.TIME_UNSET;
        LiveLatency.Action latencyAction = liveLatency.update(now, queuedMs,
                liveFeed && receiving && !retryPending && !talking && player.isPlaying());
        if (latencyAction == LiveLatency.Action.REJOIN) {
            Log.i("NurseryStream", "Rejoining RTSP after sustained queue of " + queuedMs + " ms");
            outageSince = now;
            setStatus(Connection.RECONNECTING, "Catching up to live…");
            openStream();
            return;
        }
        setPlaybackSpeed(latencyAction.speed);
        if (receiving && !retryPending) {
            outageSince = 0;
            setStatus(Connection.LIVE, "");
            return;
        }
        if (status == Connection.LIVE && ready && !retryPending && watchVideo && videoProgress == 0
                && now - videoWatchSince < STALL_MS && (!hasAudio || isRecent(audioProgress, now))) {
            // A newly attached surface needs a short grace period before producing frames.
            return;
        }
        if (outageSince == 0) outageSince = now;
        if (now - outageSince >= OFFLINE_MS) setStatus(Connection.OFFLINE, detail);
        else if (status == Connection.LIVE) setStatus(Connection.RECONNECTING, "Waiting for the camera stream…");
        if (!retryPending && retryDue(ready, now, attemptSince, outageSince)) {
            retryStream("The camera feed stalled. Trying to reconnect…");
        }
    }

    static boolean retryDue(boolean ready, long now, long attemptSince, long outageSince) {
        long attemptLimit = ready ? STALL_MS : OFFLINE_MS;
        return now - Math.max(attemptSince, outageSince) >= attemptLimit;
    }

    private static boolean isRecent(long sample, long now) {
        return sample != 0 && now - sample < STALL_MS;
    }

    private static int outputCount(DecoderCounters counters) {
        if (counters == null) return 0;
        counters.ensureUpdated();
        return counters.renderedOutputBufferCount;
    }

    private void openStream() {
        attemptSince = SystemClock.elapsedRealtime();
        nextLatencyReport = attemptSince + 5_000;
        liveLatency.reset();
        setPlaybackSpeed(1f);
        audioProgress = videoProgress = 0;
        checkVideo = false;
        player.setMediaSource(new RtspMediaSource.Factory().setForceUseRtpTcp(true)
                .createMediaSource(MediaItem.fromUri(streamUrl)));
        player.prepare();
        player.play();
    }

    private void setPlaybackSpeed(float speed) {
        if (player.getPlaybackParameters().speed != speed) player.setPlaybackSpeed(speed);
    }

    private void retryStream(String message) {
        if (outageSince == 0) outageSince = SystemClock.elapsedRealtime();
        setStatus(status == Connection.OFFLINE ? Connection.OFFLINE : Connection.RECONNECTING, message);
        handler.removeCallbacks(retry);
        retryPending = true;
        handler.postDelayed(retry, 2_000);
    }

    private static String counters(DecoderCounters counters) {
        if (counters == null) return "uninitialized";
        counters.ensureUpdated();
        return "in=" + counters.queuedInputBufferCount + " rendered="
                + counters.renderedOutputBufferCount + " dropped=" + counters.droppedBufferCount;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(750, 2_500, 300, 500)
                .build();
        player = new ExoPlayer.Builder(this).setLoadControl(loadControl).build();
        player.setWakeMode(C.WAKE_MODE_NETWORK);
        monitorWakeLock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NurseryStream:monitor");
        monitorWakeLock.setReferenceCounted(false);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenState, filter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(screenState, filter);
        updateListenVolume();
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (!requested) return;
                if (state == Player.STATE_BUFFERING) {
                    liveLatency.reset();
                    setPlaybackSpeed(1f);
                    Log.i("NurseryStream", "Buffering at positionMs=" + player.getCurrentPosition());
                }
                if (state == Player.STATE_ENDED) {
                    retryStream("The camera stopped sending the stream. Trying to reconnect…");
                }
            }

            @Override public void onPlayerError(PlaybackException error) {
                if (!requested) return;
                Log.w("NurseryStream", "Playback error " + error.getErrorCodeName());
                retryStream(playbackError(error.errorCode));
            }

            @Override public void onRenderedFirstFrame() {
                Log.i("NurseryStream", "First video frame");
            }

            @Override public void onVideoSizeChanged(VideoSize size) {
                if (video != null) video.setVideoSize(size);
                Log.i("NurseryStream", "Video size " + size.width + "x" + size.height);
            }
        });
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Nursery Stream playback", NotificationManager.IMPORTANCE_LOW));
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(ALERT_CHANNEL, "Nursery connection alerts", NotificationManager.IMPORTANCE_HIGH));
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        if (ACTION_STOP.equals(intent.getAction())) {
            requested = false;
            handler.removeCallbacks(retry);
            retryPending = false;
            handler.removeCallbacks(samplePlayback);
            handler.removeCallbacks(monitor);
            player.stop();
            player.clearMediaItems();
            if (monitorWakeLock.isHeld()) monitorWakeLock.release();
            stopForeground(STOP_FOREGROUND_REMOVE);
            setStatus(Connection.STOPPED, "");
            stopSelf();
        } else if (ACTION_PLAY.equals(intent.getAction())) {
            String url = intent.getStringExtra(EXTRA_URL);
            if (url == null || url.isEmpty()) return START_NOT_STICKY;
            startForeground(1, notification(Connection.CONNECTING));
            monitorWakeLock.acquire();
            requested = true;
            streamUrl = url;
            outageSince = SystemClock.elapsedRealtime();
            handler.removeCallbacks(retry);
            retryPending = false;
            setStatus(Connection.CONNECTING, "");
            openStream();
            updateListenVolume();
            handler.removeCallbacks(monitor);
            handler.postDelayed(monitor, 1_000);
            handler.removeCallbacks(samplePlayback);
            samplesRemaining = 15;
            handler.postDelayed(samplePlayback, 1_000);
        }
        return START_NOT_STICKY;
    }

    private Notification notification(Connection state) {
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, PlaybackService.class).setAction(ACTION_STOP), flags);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Nursery Stream").setContentText(state.label)
                .setContentIntent(open).setOngoing(true)
                .addAction(android.R.drawable.ic_media_pause, "Stop", stop).build();
    }

    void attachVideo(StreamVideoView view) {
        if (view == video) return;
        detachVideo();
        video = view;
        if (Build.VERSION.SDK_INT >= 34) {
            video.surface.setSurfaceLifecycle(SurfaceView.SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT);
        }
        video.setVideoSize(player.getVideoSize());
        player.setVideoSurfaceView(video.surface);
    }

    void detachVideo() {
        if (video != null) player.clearVideoSurfaceView(video.surface);
        video = null;
    }

    boolean isPlayingRequested() { return requested; }

    void updateListenVolume() {
        boolean allowedWhileLocked = getSharedPreferences("nursery", MODE_PRIVATE)
                .getBoolean(LOCKED_AUDIO, true);
        boolean interactive = getSystemService(PowerManager.class).isInteractive();
        boolean locked = getSystemService(KeyguardManager.class).isKeyguardLocked();
        float volume = !talking && shouldPlayAudio(allowedWhileLocked, interactive, locked) ? 1f : 0f;
        if (player.getVolume() != volume) {
            player.setVolume(volume);
            Log.i("NurseryStream", "Room audio " + (volume == 0f ? "muted" : "audible"));
        }
    }

    void setTalking(boolean value) {
        talking = value;
        updateListenVolume();
    }

    static boolean shouldPlayAudio(boolean allowedWhileLocked, boolean interactive, boolean locked) {
        return allowedWhileLocked || (interactive && !locked);
    }
    void addStatusListener(StatusListener listener) {
        listeners.add(listener);
        listener.onStatus(status, detail);
    }
    void removeStatusListener(StatusListener listener) { listeners.remove(listener); }
    private void setStatus(Connection state, String message) {
        boolean changed = state != status;
        if (!changed && message.equals(detail)) return;
        status = state;
        detail = message;
        for (StatusListener listener : listeners) listener.onStatus(state, message);
        if (!changed) return;
        NotificationManager notifications = getSystemService(NotificationManager.class);
        if (requested) notifications.notify(1, notification(state));
        if (state == Connection.OFFLINE) {
            PendingIntent open = PendingIntent.getActivity(this, 0,
                    new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            if (notifications.areNotificationsEnabled()) {
                notifications.notify(ALERT_ID, new Notification.Builder(this, ALERT_CHANNEL)
                        .setSmallIcon(android.R.drawable.stat_notify_error)
                        .setContentTitle("Nursery camera offline")
                        .setContentText("The live feed was interrupted. Nursery Stream is reconnecting.")
                        .setContentIntent(open).setOnlyAlertOnce(true).build());
            }
        } else {
            notifications.cancel(ALERT_ID);
        }
    }

    static String playbackError(int code) {
        return switch (code) {
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                    "The camera stream is unreachable. Check Wi-Fi and the Cloud Key address. Retrying…";
            case PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
                    PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
                    "The stream address was rejected. Copy a fresh stream URL from Protect and tap Play.";
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
                    "The phone could not decode the stream. Try another stream quality in Protect.";
            default -> "The stream could not play (" + PlaybackException.getErrorCodeName(code)
                    + "). Check the stream URL in Protect. Retrying…";
        };
    }

    @Override
    public void onDestroy() {
        requested = false;
        unregisterReceiver(screenState);
        handler.removeCallbacksAndMessages(null);
        if (monitorWakeLock.isHeld()) monitorWakeLock.release();
        getSystemService(NotificationManager.class).cancel(ALERT_ID);
        detachVideo();
        player.release();
        super.onDestroy();
    }
}
