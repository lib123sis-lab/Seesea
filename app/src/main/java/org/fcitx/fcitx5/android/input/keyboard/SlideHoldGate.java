// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard;
/** Pure geometry/time gate, shared by keyboard and handwriting delete controls. */
public final class SlideHoldGate {
 private final float density;
 private float startX,startY,anchorX,anchorY,lastX,lastY;
 private boolean eligible;
 private long settledAt;
 private boolean tracking;
 public SlideHoldGate(float density){this.density=density;}
 public void down(float x,float y,long now){startX=anchorX=lastX=x;startY=anchorY=lastY=y;settledAt=now;tracking=false;eligible=false;}
 public boolean move(float x,float y,long now){
  lastX=x;lastY=y;boolean inside=x-startX<=-24*density && Math.abs(y-startY)<=48*density;
  if(tracking && inside!=eligible){anchorX=x;anchorY=y;settledAt=now;}
  eligible=inside;
  if(!tracking && inside){tracking=true;anchorX=x;anchorY=y;settledAt=now;}
  if(tracking && (Math.abs(x-anchorX)>8*density || Math.abs(y-anchorY)>8*density)){anchorX=x;anchorY=y;settledAt=now;}
  return tracking;
 }
 public boolean settled(long now){return tracking && lastX-startX<=-24*density && Math.abs(lastY-startY)<=48*density && now-settledAt>=450;}
 public long remaining(long now){return Math.max(0,450-(now-settledAt));}
 public boolean tracking(){return tracking;}
 public void reset(){tracking=false;}
}
