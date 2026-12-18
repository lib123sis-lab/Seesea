// SPDX-License-Identifier: BSD-3-Clause
// Adapted from Zinnia, Copyright (C) 2008 Taku Kudo; full notice: assets/handwriting/ZINNIA-LICENSE-BSD.txt.
package org.fcitx.fcitx5.android.input.handwriting.offline;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
/** Pretrained ordered-stroke SVM; margins are not probabilities. One character only. */
public final class ZinniaModel {
 private static final int MAGIC=0x0ef71821, MAX_FEATURE=2000050;
 private final BitSet bmpLabels=new BitSet();
 boolean coversBmp(char glyph){return bmpLabels.get(glyph);}
 private final String[] labels; private final float[] biases,weights;
 private final int[] indices,offsets;
 // Stroke vertices end at 50,012, inter-stroke links at 149,012. The intervening
 // model coordinates never receive a value, so map the entire zero gap to one slot.
 private static final int UNUSED=150000, COUNT_BASE=UNUSED+1;
 private final float[] features=new float[COUNT_BASE+51];
 private static int slot(int index){
  return index<UNUSED?index:index<2000000?UNUSED:COUNT_BASE+index-2000000;
 }
 public static final class Match {
  public final String text; public final float score;
  Match(String text,float score){this.text=text;this.score=score;}
 }
 public ZinniaModel(InputStream source)throws IOException {
  byte[] data;
  // The signed asset's little-endian header carries its exact size. Avoid a growing
  // ByteArrayOutputStream and a second full-model copy during each panel attachment.
  try(DataInputStream in=new DataInputStream(source)){
   byte[] header=new byte[12];
   in.readFully(header);
   int size=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt()^MAGIC;
   if(size<header.length||size>40_000_000)throw new IOException("Invalid stroke model size");
   data=new byte[size];
   System.arraycopy(header,0,data,0,header.length);
   in.readFully(data,header.length,size-header.length);
   if(in.read()!=-1)throw new IOException("Trailing stroke data");
  }
  ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
  if(data.length<12||(b.getInt()^MAGIC)!=data.length||b.getInt()!=1)throw new IOException("Invalid stroke model header");
  int count=b.getInt();if(count<1||count>20000)throw new IOException("Invalid stroke label count");
  labels=new String[count];biases=new float[count];offsets=new int[count+1];
  int nodes=(data.length-12-count*20)/8;if(nodes<0)throw new IOException("Truncated stroke model");
  indices=new int[nodes];weights=new float[nodes];int used=0;
  try{
   for(int i=0;i<count;i++){
    byte[] label=new byte[16];b.get(label);int len=0;while(len<16&&label[len]!=0)len++;
    if(len==0||len==16)throw new IOException("Invalid stroke label");labels[i]=new String(label,0,len,StandardCharsets.UTF_8);
    if(labels[i].length()==1)bmpLabels.set(labels[i].charAt(0));
    biases[i]=b.getFloat();if(!Float.isFinite(biases[i]))throw new IOException("Invalid stroke bias");offsets[i]=used;int previous=-1;
    while(true){int index=b.getInt();float weight=b.getFloat();if(index==-1)break;
     if(index<0||index>MAX_FEATURE||index<=previous||!Float.isFinite(weight)||used>=nodes)throw new IOException("Invalid stroke feature");
     indices[used]=slot(index);weights[used++]=weight;previous=index;
    }
   }
  }catch(BufferUnderflowException e){throw new IOException("Truncated stroke model",e);}
  offsets[count]=used;if(b.hasRemaining())throw new IOException("Trailing stroke data");
 }
 public int size(){return labels.length;}
 public synchronized List<Match> classify(float[][][] strokes,int limit){
  if(strokes==null||strokes.length==0||strokes.length>50||limit<=0)return Collections.emptyList();
  Arrays.fill(features,0);features[0]=1;float[] prev=null;
  for(int sid=0;sid<strokes.length;sid++){
   float[][] s=strokes[sid];if(s==null||s.length==0)return Collections.emptyList();
   for(float[] p:s)if(p==null||p.length<2||!Float.isFinite(p[0])||!Float.isFinite(p[1]))return Collections.emptyList();
   vertex(features,sid,s,0,s.length-1,0);if(prev!=null)basic(features,100000+sid*1000,prev,s[0]);prev=s[s.length-1];
  }
  features[COUNT_BASE]=strokes.length;features[COUNT_BASE+strokes.length]=10;
  PriorityQueue<Match> best=new PriorityQueue<>(Comparator.comparingDouble(m->m.score));
  for(int c=0;c<labels.length;c++){
   double score=biases[c];for(int j=offsets[c];j<offsets[c+1];j++)score+=(float)(features[indices[j]]*weights[j]);
   if(best.size()<limit)best.add(new Match(labels[c],(float)score));
   else if((float)score>best.peek().score){best.poll();best.add(new Match(labels[c],(float)score));}
  }
  List<Match> out=new ArrayList<>(best);out.sort(Comparator.comparingDouble((Match m)->m.score).reversed());return Collections.unmodifiableList(out);
 }
 private static void vertex(float[] f,int sid,float[][] s,int first,int last,int id){
  if(id>50)return;basic(f,sid*1000+20*id,s[first],s[last]);if(first==last)return;
  float a=s[last][0]-s[first][0],b=s[last][1]-s[first][1];
  float c=(float)((double)(s[last][1]*s[first][0])-(double)(s[last][0]*s[first][1]));float max=-1;int best=first;
  for(int i=first;i<last;i++){float d=Math.abs(a*s[i][1]-b*s[i][0]+c);if(d>max){max=d;best=i;}}
  float dist=max*max/(a*a+b*b);if(dist>.001f&&best>first&&best<last){vertex(f,sid,s,first,best,id*2+1);vertex(f,sid,s,best,last,id*2+2);}
 }
 private static void basic(float[] f,int o,float[] a,float[] b){
  float dx=b[0]-a[0],dy=b[1]-a[1];f[o+1]=10*(float)Math.sqrt(dx*dx+dy*dy);f[o+2]=(float)Math.atan2(dy,dx);
  f[o+3]=10*(a[0]-.5f);f[o+4]=10*(a[1]-.5f);f[o+5]=10*(b[0]-.5f);f[o+6]=10*(b[1]-.5f);
  f[o+7]=(float)Math.atan2(a[1]-.5f,a[0]-.5f);f[o+8]=(float)Math.atan2(b[1]-.5f,b[0]-.5f);
  float ax=a[0]-.5f,ay=a[1]-.5f,bx=b[0]-.5f,by=b[1]-.5f;
  f[o+9]=10*(float)Math.sqrt(ax*ax+ay*ay);f[o+10]=10*(float)Math.sqrt(bx*bx+by*by);f[o+11]=5*dx;f[o+12]=5*dy;
 }
}
