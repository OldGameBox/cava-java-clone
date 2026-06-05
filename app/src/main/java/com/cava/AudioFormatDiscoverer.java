package com.cava;

import javax.sound.sampled.*;

public class AudioFormatDiscoverer {

    public static AudioFormat[] getSupportedFormats(Mixer mixer) {
        // 1. Create a template Line.Info for a TargetDataLine
        Line.Info targetLineInfo = new Line.Info(TargetDataLine.class);
        
        // 2. Check if the mixer even supports input lines
        if (!mixer.isLineSupported(targetLineInfo)) {
            System.out.println("This mixer does not support audio input.");
            return new AudioFormat[0];
        }

        // 3. Get the detailed Line.Info arrays from the mixer
        Line.Info[] lineInfos = mixer.getTargetLineInfo(targetLineInfo);
        
        for (Line.Info info : lineInfos) {
            // Check if it's an instance of DataLine.Info (which holds formats)
            if (info instanceof DataLine.Info) {
                DataLine.Info dataLineInfo = (DataLine.Info) info;
                
                // 4. Extract the supported formats array
                AudioFormat[] formats = dataLineInfo.getFormats();
                
                return formats; // Return the first valid array of formats found
            }
        }
        
        return new AudioFormat[0];
    }

    public static AudioFormat getBestSupportedFormat(Mixer mixer) {
    AudioFormat[] supported = getSupportedFormats(mixer);
    
    // 1. Look for a fully specified format first
    for (AudioFormat format : supported) {
        if (format.getSampleRate() != AudioSystem.NOT_SPECIFIED) {
            return format; // Return the hardware's preferred default
        }
    }
    
    // 2. Fallback: Test common standard formats if the OS lied/returned empty
    AudioFormat[] commonFormats = {
        new AudioFormat(44100.0f, 16, 1, true, false), // 44.1kHz Mono
        new AudioFormat(48000.0f, 16, 2, true, false), // 48kHz Stereo
        new AudioFormat(16000.0f, 16, 1, true, false)  // 16kHz Mono (VoIP/Speech)
    };
    
    for (AudioFormat testFormat : commonFormats) {
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, testFormat);
        if (mixer.isLineSupported(info)) {
            return testFormat; // Found a standard format the hardware agrees to support!
        }
    }
    
    return null; // Truly no format supported
}
}