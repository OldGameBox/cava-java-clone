package com.cava;

import java.util.ArrayList;
import javax.sound.sampled.*;

public class AudioDeviceSelector {
    
    public static ArrayList<Mixer> getAvailableInputDevices() {
        Mixer.Info[] mixerInfos = AudioSystem.getMixerInfo();
        ArrayList<Mixer> output = new ArrayList<Mixer>();
        
        // Template to look for input capabilities
        Line.Info targetLineTemplate = new Line.Info(TargetDataLine.class);

        for (int i = 0; i < mixerInfos.length; i++) {
            Mixer mixer = AudioSystem.getMixer(mixerInfos[i]);
            
            // 1. Initial check: Does it support input/target lines?
            if (mixer.getTargetLineInfo().length > 0) {
                
                // 2. Extra check: Does it actually advertise supported formats?
                if (hasSupportedFormats(mixer, targetLineTemplate)) {
                    output.add(mixer);
                }
            }
        }
        return output;
    }

    /**
     * Helper method that inspects the mixer's target lines 
     * to ensure it explicitly provides supported audio formats.
     */
    private static boolean hasSupportedFormats(Mixer mixer, Line.Info template) {
        Line.Info[] lineInfos = mixer.getTargetLineInfo(template);
        
        for (Line.Info info : lineInfos) {
            if (info instanceof DataLine.Info) {
                DataLine.Info dataLineInfo = (DataLine.Info) info;
                AudioFormat[] formats = dataLineInfo.getFormats();
                
                // If we find an input line that has 1 or more formats, it's valid!
                if (formats != null && formats.length > 0) {
                    return true;
                }
            }
        }
        return false;
    }

    public static String[] getInformation(Mixer mixer) {
        Mixer.Info mixerInfo = mixer.getMixerInfo();
        return new String[] { 
            mixerInfo.getName(), 
            mixerInfo.getDescription(), 
            mixerInfo.getVendor() 
        };
    }
}