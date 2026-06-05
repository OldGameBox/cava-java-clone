package com.cava;

import java.util.concurrent.LinkedBlockingQueue;
import javax.sound.sampled.*;

public class AudioRecorder implements Runnable {
    private final Mixer selectedMixer;
    private final AudioFormat audioFormat;
    private final LinkedBlockingQueue<byte[]> audioQueue;
    private boolean isRecording = false;

    // Performance Metric
    private volatile double avgCaptureTimeMs = 0.0;

    public AudioRecorder(Mixer mixer, AudioFormat format, LinkedBlockingQueue<byte[]> audioQueue) {
        this.selectedMixer = mixer;
        this.audioFormat = format;
        this.audioQueue = audioQueue;
    }

    public void startRecording() {
        if (this.isRecording) return;
        this.isRecording = true;
        new Thread(this).start();
    }

    public void stopRecording() {
        this.isRecording = false;
    }

    public double getAvgCaptureTimeMs() {
        return avgCaptureTimeMs;
    }

    @Override
    public void run() {
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, audioFormat);
        TargetDataLine line = null;
        try {
            line = (TargetDataLine) selectedMixer.getLine(info);
            line.open(audioFormat);
            line.start();
            
            while (isRecording) {
                byte[] buffer = new byte[256]; 
                
                // --- TIMING START ---
                long startNanos = System.nanoTime();
                
                int bytesRead = line.read(buffer, 0, buffer.length);
                
                // --- TIMING END ---
                long endNanos = System.nanoTime();
                double captureTimeMs = (endNanos - startNanos) / 1_000_000.0;
                
                // Smooth the metric using a moving average
                if (avgCaptureTimeMs == 0.0) avgCaptureTimeMs = captureTimeMs;
                else avgCaptureTimeMs = (avgCaptureTimeMs * 0.9) + (captureTimeMs * 0.1);

                if (bytesRead > 0) {
                    boolean accepted = audioQueue.offer(buffer);
                    if (!accepted) {
                        // Suppress print to avoid UI corruption, can be logged elsewhere
                    }
                }
            }
        } catch (LineUnavailableException e) {
            e.printStackTrace();
        } finally {
            if (line != null) {
                line.stop();
                line.close();
            }
        }
    }
}