// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice;

/** Lightweight PCM energy endpointing, not a speech classifier or noise suppressor.
 * All captured samples (including silence) must still reach the recognizer.
 */
public final class VoiceEndpointDetector {
 public enum Decision { CONTINUE, SILENCE, NO_SPEECH, LIMIT }
 private static final int RATE=16000;
 private long samples, lastLoudSample;
 private int loudRun;
 private boolean heardActivity;
 private double noise=100;
 private Decision decision=Decision.CONTINUE;
 public Decision accept(short[] pcm,int count) {
  return accept(pcm,count,false);
 }
 public Decision accept(short[] pcm,int count,boolean decoderActivity) {
  if(count<0 || count>pcm.length)throw new IllegalArgumentException("PCM count");
  if(decision!=Decision.CONTINUE || count==0)return decision;
  double sum=0, square=0;
  for(int i=0;i<count;i++) { double value=pcm[i];sum+=value;square+=value*value; }
  double rms=Math.sqrt(Math.max(0,square/count-(sum/count)*(sum/count)));
  samples+=count;
  if(rms>Math.max(450,noise*3)) {
   loudRun+=count;
   lastLoudSample=samples;
   if(loudRun>=RATE/5)heardActivity=true;
  } else {
   loudRun=0;
   noise=.95*noise+.05*rms;
  }
  if(decoderActivity) { heardActivity=true; lastLoudSample=samples; }
  if(samples>=120L*RATE)decision=Decision.LIMIT;
  else if(!heardActivity && samples>=8L*RATE)decision=Decision.NO_SPEECH;
  // Energy can fall below the threshold before a word ends. Leave room for
  // quieter endings and natural pauses; do not lower the activity threshold
  // and accidentally latch steady room noise until the recording limit.
  else if(heardActivity && samples-lastLoudSample>=RATE*32L/10)decision=Decision.SILENCE;
  return decision;
 }
}
