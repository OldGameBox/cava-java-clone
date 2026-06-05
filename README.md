# cava-java-clone

A terminal-based audio spectrum visualizer written in Java, inspired by [CAVA](https://github.com/karlstav/cava) (Console-based Audio Visualizer for ALSA). This project captures live audio from your system's input devices, performs real-time FFT analysis, and renders a colorful bar graph directly in the terminal using ANSI escape codes.

## Features

- **Live audio capture** from any Java Sound API–compatible input device (microphone, loopback, virtual cable, etc.)
- **Real-time FFT spectrum analysis** with a Hann window and logarithmic frequency binning
- **Smooth bar animation** using attack/decay smoothing for natural rise and fall
- **Interactive controls** — adjust sensitivity, bar count, and display modes at runtime
- **Debug overlay** with FPS, queue depths, and per-stage timing metrics
- **Multi-threaded pipeline** designed to keep the render loop responsive under load

## Requirements

| Requirement | Version |
|-------------|---------|
| Java (JDK)  | 21+     |
| Gradle      | 9.x (wrapper included) |
| Terminal    | ANSI color support (most modern terminals) |
| OS          | Linux, macOS, or Windows with a working Java Sound input stack |

> **Note:** On Linux, you may need PulseAudio/PipeWire loopback modules or a virtual sink (e.g. `pavucontrol`) to visualize system audio rather than a physical microphone.

## Quick Start

```bash
# Clone the repository
git clone https://github.com/<your-username>/cava-java-clone.git
cd cava-java-clone

# Build the project
./gradlew build

# Run the visualizer (interactive device selection)
./gradlew run

# Or run the installed distribution
./gradlew installDist
./app/build/install/app/bin/app
```

On startup, the application lists all detected input devices. Enter the number corresponding to your desired source and press Enter.

## Keyboard Shortcuts

| Key | Action |
|-----|--------|
| `Q` | Quit the application |
| `F` | Toggle frequency labels (Hz labels below bars) |
| `I` | Toggle debug info overlay (FPS, queue sizes, timing) |
| `↑` | Increase sensitivity (+20) |
| `↓` | Decrease sensitivity (−20) |
| `→` | Increase number of bars (+1, max 20) |
| `←` | Decrease number of bars (−1, min 1) |
| `Ctrl+C` | Force quit (handled same as `Q`) |

### Sensitivity

Sensitivity controls how tall the bars appear relative to the detected audio level. The multiplier starts at **100** and is clamped to a minimum of **10**. Higher values make quiet sounds more visible; lower values reduce visual noise.

### Bar Count

The number of frequency bars defaults to **10** and can be adjusted between **1** and **20** using the arrow keys. Bars are distributed logarithmically across the audible spectrum for a musically intuitive layout.

## Architecture

The application follows a **producer–consumer pipeline** with three dedicated threads plus the main render loop. Audio flows through bounded queues to decouple capture rate from processing and display rate.

```mermaid
flowchart LR
    subgraph capture [Capture Thread]
        AR[AudioRecorder]
    end

    subgraph process [Processor Thread]
        AP[AudioProcessor]
    end

    subgraph ui [Main Thread]
        RL[Render Loop]
    end

    subgraph input [Input Thread]
        IT[Keyboard Handler]
    end

    Mic[(Input Device)] --> AR
    AR -->|byte chunks| AQ[(audioQueue)]
    AQ --> AP
    AP -->|VisualizerFrame| FQ[(frameQueue)]
    FQ --> RL
    IT -->|controls| AP
    IT -->|flags| RL
    RL -->|ANSI output| Term[(Terminal)]
```

### Component Overview

| Class | Responsibility |
|-------|----------------|
| `App` | Entry point, device selection, thread orchestration, terminal rendering |
| `AudioDeviceSelector` | Discovers mixers with valid `TargetDataLine` input and supported formats |
| `AudioFormatDiscoverer` | Selects the best available `AudioFormat` for the chosen device |
| `AudioRecorder` | Captures 256-byte PCM chunks from the input line into `audioQueue` |
| `AudioProcessor` | Sliding-window FFT, magnitude calculation, log binning, smoothing |
| `VisualizerFrame` | Immutable snapshot of bar heights and frequency labels for one draw cycle |

### Data Flow

1. **Capture** — `AudioRecorder` opens a `TargetDataLine` on the selected `Mixer` and reads 256-byte buffers (~128 PCM16 samples at typical rates) in a tight loop, pushing each chunk into a `LinkedBlockingQueue<byte[]>` (capacity 100).

2. **Process** — `AudioProcessor` consumes chunks and maintains a **2048-sample sliding window**. Each iteration:
   - Shifts history and appends new samples
   - Applies a **Hann window** to reduce spectral leakage
   - Runs a **real forward FFT** (JTransforms `FloatFFT_1D`)
   - Computes magnitude per frequency bin
   - Groups bins **logarithmically** into N bars
   - Converts magnitudes to dB, normalizes against a −70 dB noise floor
   - Applies **attack/decay smoothing** before emitting a `VisualizerFrame`

3. **Render** — The main thread polls `frameQueue` at ~60 FPS, builds ANSI-colored bar strings, and writes to stdout. A dedicated input thread handles keyboard events without blocking the render loop.

### Threading Model

| Thread | Role | Blocking behavior |
|--------|------|-------------------|
| Main | Rendering + FPS calculation | Sleeps 16 ms between frames (~60 FPS cap) |
| `AudioRecorder` | Microphone I/O | Blocks on `TargetDataLine.read()` |
| `AudioProcessor` | FFT + binning | Blocks on `audioQueue.take()` |
| Input (daemon) | Keyboard polling | Non-blocking read with 50 ms timeout |

### Performance Optimizations

- **Frame dropping** — When `frameQueue` grows beyond one frame, it is cleared so the UI always shows the freshest spectrum (the processor can run ~340 Hz while the terminal caps at ~60 FPS).
- **Queue backpressure** — Both queues are bounded (100 slots); overflow on the audio queue is silently dropped to avoid blocking capture.
- **Precomputed Hann window** — Window factors are generated once at processor startup.
- **Exponential moving averages** — Capture and process timings use a 90/10 EMA for stable debug readouts.

### Signal Processing Details

| Parameter | Value | Purpose |
|-----------|-------|---------|
| History window | 2048 samples | FFT input size; larger window improves bass resolution |
| Hann window | Applied pre-FFT | Reduces spectral leakage at bin boundaries |
| Noise floor | −70 dB | Minimum displayed level; suppresses idle noise |
| Attack coefficient | 0.4 | How quickly bars rise to new peaks |
| Decay coefficient | 0.05 | How slowly bars fall when audio quiets |
| Frequency layout | Logarithmic | Matches human pitch perception (more resolution in low frequencies) |

## Project Structure

```
cava-java-clone/
├── app/
│   ├── build.gradle.kts          # Application module build config
│   └── src/
│       ├── main/java/com/cava/
│       │   ├── App.java                  # Main entry + render loop
│       │   ├── AudioRecorder.java        # Microphone capture
│       │   ├── AudioProcessor.java       # FFT + spectrum binning
│       │   ├── AudioDeviceSelector.java  # Device enumeration
│       │   ├── AudioFormatDiscoverer.java
│       │   └── VisualizerFrame.java      # Frame data model
│       └── test/java/com/cava/
│           └── AppTest.java
├── gradle/
│   ├── libs.versions.toml        # Dependency version catalog
│   └── wrapper/                  # Gradle wrapper
├── settings.gradle.kts
├── gradlew / gradlew.bat
└── README.md
```

## Dependencies

| Library | Purpose |
|---------|---------|
| [JTransforms](https://github.com/wendykierp/JTransforms) | Fast Fourier Transform (JTransforms 3.1) |
| [JLine 3](https://github.com/jline/jline3) | Raw terminal mode and non-blocking keyboard input |
| [Guava](https://github.com/google/guava) | General utilities (Gradle init template) |
| JUnit Jupiter | Test framework |

## Development

### Common Gradle Tasks

```bash
./gradlew build          # Compile, test, and package
./gradlew run            # Run with stdin attached (required for device selection)
./gradlew test           # Run unit tests
./gradlew installDist    # Create runnable distribution in app/build/install/
./gradlew clean          # Remove build artifacts
```

### IDE Setup

The project uses Gradle with the Java 21 toolchain. Open the repository root in IntelliJ IDEA, VS Code (with Java extensions), or Eclipse Buildship. The `.vscode/settings.json` enables automatic null analysis for Java.

### Adding a `.gitignore` for Build Artifacts

Build output (`build/`, `.gradle/`) and IDE metadata are excluded from version control. Run `./gradlew clean` before packaging releases.

## Troubleshooting

| Problem | Suggestion |
|---------|------------|
| No input devices listed | Ensure a microphone or loopback device is available; check `pavucontrol` or system sound settings |
| Bars stay flat | Increase sensitivity with `↑`; verify the correct input device is selected |
| Stuttering display | Normal under heavy load; frame dropping keeps latency low. Check debug overlay with `I` |
| `LineUnavailableException` | Another application may hold the device; close conflicting apps or choose a different source |
| Colors not showing | Use a terminal with 24-bit or 256-color ANSI support |

## License

This project is provided as-is for educational and personal use. The original [CAVA](https://github.com/karlstav/cava) project is the inspiration for the visual design and concept.

## Acknowledgments

- [CAVA](https://github.com/karlstav/cava) by Karl Stave — the original console audio visualizer
- [JTransforms](https://github.com/wendykierp/JTransforms) — high-performance FFT for Java
- [JLine](https://github.com/jline/jline3) — terminal I/O for interactive CLI applications
