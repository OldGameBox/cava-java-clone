package com.cava;

import java.util.ArrayList;
import java.util.Scanner;
import java.util.concurrent.LinkedBlockingQueue;
import javax.sound.sampled.Mixer;

import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.jline.utils.NonBlockingReader;

public class App {

    private static volatile boolean running = true;
    private static volatile boolean showFreq = true;
    private static volatile boolean showInfo = false; 

    public static void main(String[] args) throws Exception {
        ArrayList<Mixer> devices = AudioDeviceSelector.getAvailableInputDevices();
        if (devices.isEmpty()) {
            System.out.println("No input devices found.");
            return;
        }

        System.out.println("Available devices:");
        for (int i = 0; i < devices.size(); i++) {
            String[] info = AudioDeviceSelector.getInformation(devices.get(i));
            System.out.printf("[%d] %s - %s\n", i + 1, info[0], info[1]);
        }

        Scanner input = new Scanner(System.in);
        System.out.printf("\nSelect a device: (1-%d) ", devices.size());
        int number = input.nextInt();
        Mixer selectedMixer = devices.get(number - 1);
        System.out.println("Selected: " + selectedMixer.getMixerInfo().getName());

        LinkedBlockingQueue<byte[]> audioQueue = new LinkedBlockingQueue<>(100);
        LinkedBlockingQueue<VisualizerFrame> frameQueue = new LinkedBlockingQueue<>(100);
        
        int initialBars = 10;
        AudioRecorder recorder = new AudioRecorder(selectedMixer, AudioFormatDiscoverer.getBestSupportedFormat(selectedMixer), audioQueue);
        AudioProcessor processor = new AudioProcessor(audioQueue, frameQueue, initialBars);

        Thread processorThread = new Thread(processor);
        processorThread.start();
        recorder.startRecording();

        Terminal terminal = TerminalBuilder.builder().system(true).build();
        terminal.enterRawMode(); 
        NonBlockingReader reader = terminal.reader();

        System.out.print("\033[?25l\033[2J"); 

        // ---------------------------------------------------------
        // NEW: Dedicated Input Thread
        // This stops keyboard polling from blocking the render loop
        // ---------------------------------------------------------
        Thread inputThread = new Thread(() -> {
            try {
                while (running) {
                    // We can comfortably block for 50ms here since it's on its own thread
                    int key = reader.read(50); 
                    if (key != NonBlockingReader.READ_EXPIRED) {
                        if (key == 'q' || key == 'Q' || key == 3) {
                            running = false;
                        } else if (key == 'f' || key == 'F') {
                            showFreq = !showFreq;
                        } else if (key == 'i' || key == 'I') { 
                            showInfo = !showInfo;
                        } else if (key == 27) { 
                            int next1 = reader.read(10);
                            int next2 = reader.read(10);
                            if (next1 == '[') {
                                if (next2 == 'A') processor.adjustSensitivity(20); 
                                if (next2 == 'B') processor.adjustSensitivity(-20); 
                                if (next2 == 'C') processor.setBarsAmount(processor.getBarsAmount() + 1); 
                                if (next2 == 'D') processor.setBarsAmount(processor.getBarsAmount() - 1); 
                            }
                        }
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        inputThread.setDaemon(true);
        inputThread.start();

        // ---------------------------------------------------------
        // UPDATED: Pure Rendering Loop
        // ---------------------------------------------------------
        long lastFpsTime = System.currentTimeMillis();
        int framesDrawn = 0;
        int currentFps = 0;

        try {
            while (running) {
                // 1. Pull the absolute newest frame available
                VisualizerFrame frame = frameQueue.poll();
                
                if (frame != null) {
                    renderFrame(terminal, frame, audioQueue.size(), frameQueue.size(), 
                                currentFps, recorder.getAvgCaptureTimeMs(), processor.getAvgProcessTimeMs());
                    framesDrawn++;
                }

                // 2. Calculate FPS
                long now = System.currentTimeMillis();
                if (now - lastFpsTime >= 1000) {
                    currentFps = framesDrawn;
                    framesDrawn = 0;
                    lastFpsTime = now;
                }
                
                // 3. Frame Limiter (Throttle to ~60 FPS)
                // If we feed the terminal too fast, it stutters. 16ms = 60 FPS.
                Thread.sleep(16); 
            }
        } finally {
            recorder.stopRecording();
            processor.stopProcessing();
            System.out.print("\033[?25h\033[2J\033[H"); 
            terminal.close();
            System.exit(0);
        }
    }

    private static void renderFrame(Terminal terminal, VisualizerFrame frame, int audioQSize, int frameQSize, 
                                    int fps, double captureMs, double processMs) {
        int termHeight = terminal.getHeight();
        int termWidth = terminal.getWidth();
        
        int maxBarHeight = showFreq ? termHeight - 2 : termHeight - 1;
        int barsCount = frame.bars.length;
        
        int blockWidth = Math.max(1, (termWidth / barsCount) - 1);
        String barSegment = "█".repeat(blockWidth);
        String emptySegment = " ".repeat(blockWidth);

        StringBuilder sb = new StringBuilder();
        sb.append("\033[H"); 

        for (int row = maxBarHeight; row > 0; row--) {
            for (int b = 0; b < barsCount; b++) {
                int heightOfBar = Math.min(frame.bars[b], maxBarHeight);
                
                if (row > maxBarHeight * 0.8) sb.append("\033[31m");      
                else if (row > maxBarHeight * 0.5) sb.append("\033[33m"); 
                else sb.append("\033[32m");                               
                
                if (heightOfBar >= row) {
                    sb.append(barSegment).append(" ");
                } else {
                    sb.append(emptySegment).append(" ");
                }
            }
            sb.append("\033[0m\n"); 
        }

        if (showFreq) {
            sb.append("\033[36m"); 
            for (int b = 0; b < barsCount; b++) {
                String label = frame.labels[b];
                if (label.length() > blockWidth) label = label.substring(0, blockWidth);
                else label = String.format("%-" + blockWidth + "s", label);
                
                sb.append(label).append(" ");
            }
            sb.append("\033[0m");
        }

        if (showInfo) {
            sb.append("\033[1;1H\033[37;44m"); 
            sb.append(String.format(" Debug | FPS: %d | AudioQ: %d | FrameQ: %d | Capture: %.2fms | Process: %.2fms ", 
                                    fps, audioQSize, frameQSize, captureMs, processMs));
            sb.append("\033[K\033[0m"); 
        }

        System.out.print(sb.toString());
        System.out.flush();
    }
}