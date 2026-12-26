package com.example.accidentdetection.service;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioManager;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.example.accidentdetection.ui.MainActivity;

import java.util.concurrent.atomic.AtomicBoolean;

public class MicrophoneService extends Service {

    public static final String ACTION_START =
            "com.example.accidentdetection.MICROPHONE_START";
    public static final String ACTION_STOP =
            "com.example.accidentdetection.MICROPHONE_STOP";
    public static final String ACTION_STATE_CHANGED =
            "com.example.accidentdetection.MICROPHONE_STATE_CHANGED";
    public static final String EXTRA_ACTIVE = "microphone_active";

    private static final String CHANNEL_ID = "microphone_monitoring";
    private static final int NOTIFICATION_ID = 201;
    private static final int SAMPLE_RATE = 16000;
    private static final int BUFFER_SIZE = 1600;

    private final AtomicBoolean isRecording = new AtomicBoolean(false);
    private volatile AudioRecord audioRecord;
    private volatile Thread recordingThread;

    public static volatile boolean recordingActive = false;
    public static volatile float latestRmsDbfs = -120f;
    public static volatile float latestPeakAmplitude = 0f;
    public static volatile float latestCrestFactor = 0f;
    public static volatile boolean latestSoundBurst = false;
    public static volatile long latestSampleTimeMs = 0L;
    public static volatile long latestSoundBurstTimeMs = -1L;
    /** How many dB louder the last burst was than the background. Written BEFORE the time. */
    public static volatile float latestSoundBurstDbAbove = 0f;

    private float backgroundRmsDbfs = -60f;
    private boolean backgroundInitialized = false;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;

        if (ACTION_STOP.equals(action)) {
            stopRecording();
            resetMetrics();
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        Thread existingThread = recordingThread;
        if (isRecording.get() || (existingThread != null && existingThread.isAlive())) {
            return START_NOT_STICKY;
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            publishRecordingState(false);
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        resetMetrics();
        backgroundRmsDbfs = -60f;
        backgroundInitialized = false;

        try {
            startMicrophoneForeground();
            startRecording();
        } catch (SecurityException | IllegalStateException e) {
            isRecording.set(false);
            publishRecordingState(false);
            stopSelf(startId);
        }

        return START_NOT_STICKY;
    }

    private void startMicrophoneForeground() {
        Notification notification = buildNotification();

        // The microphone foreground-service type was added in API 30.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            );
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void startRecording() {
        int minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
        );

        if (minBuffer <= 0) {
            publishRecordingState(false);
            stopSelf();
            return;
        }

        int bufferBytes = Math.max(minBuffer, BUFFER_SIZE * 2);
        AudioRecord recorder = null;

        try {
            recorder = createRecorder(bufferBytes);

            if (recorder == null) {
                publishRecordingState(false);
                stopSelf();
                return;
            }

            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                recorder.release();
                publishRecordingState(false);
                stopSelf();
                return;
            }

            audioRecord = recorder;
            recorder.startRecording();

            if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                audioRecord = null;
                recorder.release();
                publishRecordingState(false);
                stopSelf();
                return;
            }

            isRecording.set(true);
            publishRecordingState(true);

            Thread thread = new Thread(
                    this::processMicrophoneInput,
                    "MicrophoneAnalysisThread"
            );
            recordingThread = thread;
            thread.start();

        } catch (SecurityException | IllegalStateException | IllegalArgumentException e) {
            isRecording.set(false);
            publishRecordingState(false);

            if (recorder != null) {
                try {
                    recorder.release();
                } catch (Exception ignored) {
                }
            }

            audioRecord = null;
            recordingThread = null;
            stopSelf();
        }
    }

    private void processMicrophoneInput() {
        short[] audioBuffer = new short[BUFFER_SIZE];
        AudioRecord recorder = audioRecord;

        try {
            while (isRecording.get() && recorder != null) {
                int samplesRead = recorder.read(
                        audioBuffer,
                        0,
                        audioBuffer.length,
                        AudioRecord.READ_BLOCKING
                );

                if (!isRecording.get()) {
                    break;
                }

                if (samplesRead > 0) {
                    analyzeSound(audioBuffer, samplesRead);
                } else if (samplesRead < 0) {
                    break;
                }
            }
        } catch (SecurityException | IllegalStateException ignored) {
            // The service will clean up below if recording becomes unavailable.
        } finally {
            isRecording.set(false);
            publishRecordingState(false);

            if (recorder != null) {
                try {
                    recorder.stop();
                } catch (Exception ignored) {
                }
                try {
                    recorder.release();
                } catch (Exception ignored) {
                }
            }

            if (audioRecord == recorder) {
                audioRecord = null;
            }
            recordingThread = null;
            resetMetrics();
            stopSelf();
        }
    }

    /**
     * Prefers a source without automatic gain control, which squashes a sudden bang.
     * Falls back to the normal microphone when the phone does not offer one.
     */
    private AudioRecord createRecorder(int bufferBytes) {
        int[] sources;
        AudioManager audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        boolean unprocessed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                && audioManager != null
                && "true".equals(audioManager.getProperty(
                AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED));
        if (unprocessed) {
            sources = new int[]{MediaRecorder.AudioSource.UNPROCESSED,
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC};
        } else {
            sources = new int[]{MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    MediaRecorder.AudioSource.MIC};
        }

        for (int source : sources) {
            AudioRecord candidate = null;
            try {
                candidate = new AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, bufferBytes);
                if (candidate.getState() == AudioRecord.STATE_INITIALIZED) {
                    return candidate;
                }
                candidate.release();
            } catch (RuntimeException e) {
                if (candidate != null) candidate.release();
            }
        }
        return null;
    }

    private void analyzeSound(short[] samples, int count) {
        if (count <= 0) {
            return;
        }

        double sumSquares = 0;
        int peak = 0;

        for (int i = 0; i < count; i++) {
            int value = samples[i];
            int absoluteValue = Math.abs(value);
            sumSquares += (double) value * value;
            if (absoluteValue > peak) {
                peak = absoluteValue;
            }
        }

        double rms = Math.sqrt(sumSquares / count);
        float rmsDbfs = rms <= 0
                ? -120f
                : (float) (20.0 * Math.log10(rms / 32768.0));
        float peakAmplitude = peak / 32768f;
        float crestFactor = rms > 0 ? (float) (peak / rms) : 0f;

        if (!backgroundInitialized) {
            backgroundRmsDbfs = rmsDbfs;
            backgroundInitialized = true;
        }

        boolean soundBurst = rmsDbfs > -45f
                && rmsDbfs > backgroundRmsDbfs + 12f
                && crestFactor > 2.5f;

        if (!soundBurst) {
            backgroundRmsDbfs = 0.95f * backgroundRmsDbfs + 0.05f * rmsDbfs;
        }

        long now = SystemClock.elapsedRealtime();
        latestRmsDbfs = rmsDbfs;
        latestPeakAmplitude = peakAmplitude;
        latestCrestFactor = crestFactor;
        latestSoundBurst = soundBurst;
        latestSampleTimeMs = now;

        if (soundBurst) {
            // A burst can span several 100 ms blocks: keep the loudest block of the burst.
            boolean sameBurst = latestSoundBurstTimeMs >= 0 && now - latestSoundBurstTimeMs < 500;
            float dbAbove = rmsDbfs - backgroundRmsDbfs;
            latestSoundBurstDbAbove = sameBurst
                    ? Math.max(latestSoundBurstDbAbove, dbAbove) : dbAbove;
            latestSoundBurstTimeMs = now;          // after the loudness, so a reader sees both
        }
    }

    private void stopRecording() {
        isRecording.set(false);
        publishRecordingState(false);

        AudioRecord recorder = audioRecord;
        if (recorder != null) {
            try {
                // Stop unblocks a thread waiting inside read(); that thread releases the recorder.
                recorder.stop();
            } catch (Exception ignored) {
            }
        }
    }

    private static void resetMetrics() {
        latestRmsDbfs = -120f;
        latestPeakAmplitude = 0f;
        latestCrestFactor = 0f;
        latestSoundBurst = false;
        latestSampleTimeMs = 0L;
        latestSoundBurstTimeMs = -1L;
        latestSoundBurstDbAbove = 0f;
    }

    private void publishRecordingState(boolean active) {
        recordingActive = active;
        Intent stateIntent = new Intent(ACTION_STATE_CHANGED);
        stateIntent.setPackage(getPackageName());
        stateIntent.putExtra(EXTRA_ACTIVE, active);
        sendBroadcast(stateIntent);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }

        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Microphone monitoring",
                NotificationManager.IMPORTANCE_LOW
        );
        channel.setDescription("Microphone is analyzing sound for accident detection");

        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                201,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Sound monitoring active")
                .setContentText("Analyzing sound for accident detection")
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .build();
    }

    @Override
    public void onDestroy() {
        stopRecording();
        resetMetrics();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }

        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
