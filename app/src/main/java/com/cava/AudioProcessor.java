package com.cava;

import org.jtransforms.fft.FloatFFT_1D;
import java.util.concurrent.LinkedBlockingQueue;

public class AudioProcessor implements Runnable {
    private final LinkedBlockingQueue<byte[]> audioQueue;
    private final LinkedBlockingQueue<VisualizerFrame> frameQueue;
    
    private volatile int barsAmount;
    private volatile int uiMultiplier = 100;
    private volatile boolean isRunning = true;
    private volatile double avgProcessTimeMs = 0.0;

    // --- Sliding Window Configuration ---
    // 4096 bytes = 2048 samples. We use a larger window here for better bass.
    private final int HISTORY_SAMPLES = 2048; 
    private float[] sampleHistory = new float[HISTORY_SAMPLES];

    // --- Smoothing State ---
    private volatile float[] smoothBars = new float[0];
    private final float ATTACK_COEF = 0.4f;  // 1.0 = Instant jump, 0.1 = sluggish rise
    private final float DECAY_COEF = 0.05f;  // Lower number = slower, smoother fall

    private FloatFFT_1D fft;
    private float[] windowFactors;

    public AudioProcessor(LinkedBlockingQueue<byte[]> audioQueue, LinkedBlockingQueue<VisualizerFrame> frameQueue, int barsAmount) {
        this.audioQueue = audioQueue;
        this.frameQueue = frameQueue;
        this.barsAmount = barsAmount;
        
        // Pre-initialize FFT and Hann Window based on our fixed history size
        this.fft = new FloatFFT_1D(HISTORY_SAMPLES);
        this.windowFactors = generateHannWindow(HISTORY_SAMPLES);
    }

    public void stopProcessing() { this.isRunning = false; }
    public void setBarsAmount(int amount) { this.barsAmount = Math.max(1, Math.min(20, amount)); }
    public int getBarsAmount() { return this.barsAmount; }
    public void adjustSensitivity(int delta) { this.uiMultiplier = Math.max(10, this.uiMultiplier + delta); }
    public double getAvgProcessTimeMs() { return avgProcessTimeMs; }

    @Override
    public void run() {
        while (isRunning || !audioQueue.isEmpty()) {
            try {
                byte[] audioChunk = audioQueue.take();
                long startNanos = System.nanoTime();
                
                // 1. Convert new tiny chunk (256 bytes) to Floats (128 samples)
                int newSamplesCount = audioChunk.length / 2;
                float[] newSamples = new float[newSamplesCount];
                for (int i = 0, s = 0; i < audioChunk.length; i += 2, s++) {
                    int low = audioChunk[i] & 0xFF;
                    int high = audioChunk[i + 1];
                    short pcm16 = (short) ((high << 8) | low);
                    newSamples[s] = pcm16 / 32768.0f;
                }

                // 2. Shift the sliding window left to make room for new samples
                System.arraycopy(sampleHistory, newSamplesCount, sampleHistory, 0, HISTORY_SAMPLES - newSamplesCount);
                
                // 3. Append the new samples to the far right of the history
                System.arraycopy(newSamples, 0, sampleHistory, HISTORY_SAMPLES - newSamplesCount, newSamplesCount);

                // 4. CLONE the history buffer. 
                // We MUST do this because JTransforms FFT overwrites the array we pass into it!
                float[] workingBuffer = sampleHistory.clone();

                // 5. Apply Hann Window to the working buffer
                for (int i = 0; i < HISTORY_SAMPLES; i++) {
                    workingBuffer[i] = workingBuffer[i] * windowFactors[i];
                }

                // 6. Execute Fast Fourier Transform
                fft.realForward(workingBuffer);

                // 7. Calculate Magnitudes
                int usableBins = HISTORY_SAMPLES / 2;
                float[] magnitudes = new float[usableBins];
                for (int i = 0; i < usableBins; i++) {
                    float re = workingBuffer[2 * i];
                    float im = workingBuffer[2 * i + 1];
                    magnitudes[i] = (float) Math.sqrt(re * re + im * im);
                }

                VisualizerFrame frame = calculateLogarithmicBars(magnitudes, barsAmount, usableBins);
                
                long endNanos = System.nanoTime();
                double processTimeMs = (endNanos - startNanos) / 1_000_000.0;
                
                if (avgProcessTimeMs == 0.0) avgProcessTimeMs = processTimeMs;
                else avgProcessTimeMs = (avgProcessTimeMs * 0.9) + (processTimeMs * 0.1);

                // VERY IMPORTANT: Frame Dropping
                // Because we are running this ~340 times a second, the terminal UI cannot keep up.
                // If the UI is falling behind, we clear the queue and only give it the freshest frame.
                if (frameQueue.size() > 1) {
                    frameQueue.clear(); 
                }
                frameQueue.offer(frame);

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private float[] generateHannWindow(int size) {
        float[] window = new float[size];
        for (int i = 0; i < size; i++) {
            window[i] = (float) (0.5 * (1.0 - Math.cos(2.0 * Math.PI * i / (size - 1))));
        }
        return window;
    }

    private VisualizerFrame calculateLogarithmicBars(float[] magnitudes, int numBars, int usableBins) {
        int[] bars = new int[numBars];
        String[] labels = new String[numBars];
        int numBins = magnitudes.length;
        
        // Resize our memory array if the user pressed Left/Right to change the bar amount
        if (smoothBars.length != numBars) {
            smoothBars = new float[numBars];
        }
        
        double minLog = Math.log10(1); 
        double maxLog = Math.log10(numBins);
        double logRange = maxLog - minLog;
        float freqResolution = 22050f / usableBins; 
        float noiseFloorDb = -70.0f;

        for (int b = 0; b < numBars; b++) {
            double startLog = minLog + (b / (double) numBars) * logRange;
            double endLog = minLog + ((b + 1) / (double) numBars) * logRange;

            int startIndex = (int) Math.pow(10, startLog);
            int endIndex = (int) Math.pow(10, endLog);

            if (startIndex >= numBins) startIndex = numBins - 1;
            if (endIndex >= numBins) endIndex = numBins - 1;
            if (endIndex <= startIndex) endIndex = startIndex + 1;

            float sum = 0;
            for (int i = startIndex; i < endIndex; i++) {
                sum += magnitudes[i];
            }
            float averageMagnitude = sum / (endIndex - startIndex);
            float safeMagnitude = Math.max(averageMagnitude, 1e-6f);
            float db = (float) (20 * Math.log10(safeMagnitude));
            float normalizedHeight = (db - noiseFloorDb) / Math.abs(noiseFloorDb);
            
            if (normalizedHeight < 0.0f) normalizedHeight = 0.0f;

            // Calculate where the bar WANTS to be based on raw audio data
            float targetHeight = normalizedHeight * uiMultiplier;

            // -------------------------------------------------------------
            // SMOOTHING ALGORITHM (ATTACK / DECAY)
            // -------------------------------------------------------------
            if (targetHeight > smoothBars[b]) {
                // Audio is louder than the bar currently is -> Shoot up (Attack)
                smoothBars[b] += (targetHeight - smoothBars[b]) * ATTACK_COEF;
            } else {
                // Audio is quieter than the bar currently is -> Fall down (Decay)
                smoothBars[b] += (targetHeight - smoothBars[b]) * DECAY_COEF;
            }

            // Finally, cast the smoothed float into an integer for the terminal UI
            bars[b] = (int) smoothBars[b];

            // Calculate center frequency for the label
            int centerBin = (startIndex + endIndex) / 2;
            int hz = (int) (centerBin * freqResolution);
            labels[b] = (hz >= 1000) ? (hz / 1000) + "k " : hz + " ";
        }
        
        return new VisualizerFrame(bars, labels);
    }
}