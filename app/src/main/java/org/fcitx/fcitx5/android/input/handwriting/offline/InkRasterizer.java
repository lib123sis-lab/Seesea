// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import android.graphics.*;
import java.nio.*;

final class InkRasterizer {
    private InkRasterizer() {}

    static final class Raster {
        final FloatBuffer buffer;final int width;Raster(FloatBuffer b,int w){buffer=b;width=w;}
    }
    static Raster rasterLine(InkLayout.Line line,float factor){
        RecognitionWorker.checkCurrentJob();
        float extent=Math.max(3f,line.height>=3f?line.height:line.width),scale=38.4f/extent;
        int width=Math.max(48,((int)Math.ceil(line.width*scale+10)+7)/8*8);
        if(width>1024)throw new IllegalArgumentException("Text line too long; use continuation");
        Bitmap image=Bitmap.createBitmap(width,48,Bitmap.Config.ARGB_8888);
        try{
            Canvas canvas=new Canvas(image);canvas.drawColor(Color.WHITE);
            Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);paint.setColor(Color.BLACK);paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.25f);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
            float cx=line.left+line.width/2,cy=line.top+line.height/2;
            for(float[][] stroke:line.strokes){
                Path path=new Path();path.moveTo((stroke[0][0]-cx)*scale*factor+width/2f,(stroke[0][1]-cy)*scale*factor+24);
                for(int i=1;i<stroke.length;i++)path.lineTo((stroke[i][0]-cx)*scale*factor+width/2f,(stroke[i][1]-cy)*scale*factor+24);
                if(stroke.length==1)canvas.drawPoint((stroke[0][0]-cx)*scale*factor+width/2f,(stroke[0][1]-cy)*scale*factor+24f,paint);else canvas.drawPath(path,paint);
            }
            int[] pixels=new int[width*48];image.getPixels(pixels,0,width,0,0,width,48);
            FloatBuffer buffer=ByteBuffer.allocateDirect(width*48*3*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            for(int c=0;c<3;c++)for(int pixel:pixels)buffer.put(((pixel>>(c*8))&255)/127.5f-1f);
            buffer.flip();return new Raster(buffer,width);
        }finally{image.recycle();}
    }
    private static float pixel(float value,float factor){return ((value-.5f)*factor+.5f)*192;}
    static Bitmap drawInk(float[][][] normalized, float factor) {
        Bitmap drawing = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(drawing);canvas.drawColor(Color.WHITE);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(9);
        paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
        for(float[][] stroke:normalized) {
            Path path=new Path();path.moveTo(pixel(stroke[0][0],factor),pixel(stroke[0][1],factor));
            for(int i=1;i<stroke.length;i++)path.lineTo(pixel(stroke[i][0],factor),pixel(stroke[i][1],factor));
            if(stroke.length==1)canvas.drawPoint(pixel(stroke[0][0],factor),pixel(stroke[0][1],factor),paint);else canvas.drawPath(path,paint);
        }
        return drawing;
    }

    static FloatBuffer raster(float[][][] normalized,float factor) {
        RecognitionWorker.checkCurrentJob();
        FloatBuffer input=ByteBuffer.allocateDirect(3*48*48*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        Bitmap drawing=drawInk(normalized, factor),scaled=null;
        try {
            scaled=Bitmap.createScaledBitmap(drawing,48,48,true);
            int[] pixels=new int[48*48];scaled.getPixels(pixels,0,48,0,0,48,48);
            for(int channel=0;channel<3;channel++)for(int px:pixels)input.put(((px>>(channel*8))&255)/127.5f-1f);
            input.flip();return input;
        } finally {if(scaled!=null)scaled.recycle();drawing.recycle();}
    }
}
