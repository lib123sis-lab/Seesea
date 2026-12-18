/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard.sync;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.zip.CRC32;

/** Bounds encoded images before platform decoding; never modifies their original bytes. */
public final class ImagePayload {
    public static final int PNG=1, JPEG=2, MAX_DATA=16*1024*1024;
    private ImagePayload() {}
    public static final class Info {
        public final int format,width,height;
        public final String mime;
        private Info(int format,int width,int height) {
            if(width<=0||height<=0||width>30000||height>30000||(long)width*height>32000000)
                throw new IllegalArgumentException("Image dimensions exceed limits");
            this.format=format;this.width=width;this.height=height;
            mime=format==PNG?"image/png":"image/jpeg";
        }
    }
    public static byte[] pack(int format,byte[] data) {
        if((format!=PNG&&format!=JPEG)||data==null||data.length>MAX_DATA)throw new IllegalArgumentException("Image size exceeds limits");
        byte[] body=new byte[data.length+1];body[0]=(byte)format;
        System.arraycopy(data,0,body,1,data.length);inspect(body);return body;
    }
    public static byte[] data(byte[] body) {inspect(body);return Arrays.copyOfRange(body,1,body.length);}
    public static Info inspect(byte[] body) {
        if(body==null||body.length<4||body.length>MAX_DATA+1)throw new IllegalArgumentException("Invalid image payload");
        int format=body[0]&255;
        if(format==PNG)return png(body);
        if(format==JPEG)return jpeg(body);
        throw new IllegalArgumentException("Only PNG and JPEG images are supported");
    }
    private static int integer(byte[] data,int offset) {return ByteBuffer.wrap(data,offset,4).getInt();}
    private static Info png(byte[] body) {
        byte[] signature={(byte)137,80,78,71,13,10,26,10};
        if(body.length<46)throw new IllegalArgumentException("Truncated PNG");
        for(int n=0;n<8;n++)if(body[n+1]!=signature[n])throw new IllegalArgumentException("Invalid PNG signature");
        Info info=null;boolean pixels=false;int offset=9;
        while(offset<body.length) {
            if(body.length-offset<12)throw new IllegalArgumentException("Truncated PNG chunk");
            int size=integer(body,offset);
            if(size<0||size>body.length-offset-12)throw new IllegalArgumentException("Invalid PNG chunk size");
            int kind=integer(body,offset+4);
            CRC32 crc=new CRC32();crc.update(body,offset+4,size+4);
            if((int)crc.getValue()!=integer(body,offset+8+size))throw new IllegalArgumentException("Invalid PNG checksum");
            if(info==null) {
                if(kind!=0x49484452||size!=13)throw new IllegalArgumentException("Missing PNG header");
                info=new Info(PNG,integer(body,offset+8),integer(body,offset+12));
                if(body[offset+18]!=0||body[offset+19]!=0||(body[offset+20]&255)>1)
                    throw new IllegalArgumentException("Unsupported PNG header");
            } else if(kind==0x49484452)throw new IllegalArgumentException("Duplicate PNG header");
            if(kind==0x49444154)pixels=true;
            offset+=size+12;
            if(kind==0x49454e44) {
                if(size!=0||!pixels||offset!=body.length)throw new IllegalArgumentException("Invalid PNG end");
                return info;
            }
        }
        throw new IllegalArgumentException("Missing PNG end");
    }
    private static Info jpeg(byte[] body) {
        if((body[1]&255)!=255||(body[2]&255)!=216||body.length<8||
                (body[body.length-2]&255)!=255||(body[body.length-1]&255)!=217)
            throw new IllegalArgumentException("Invalid JPEG signature");
        int offset=3;Info info=null;
        while(offset<body.length-2) {
            if((body[offset++]&255)!=255)throw new IllegalArgumentException("Invalid JPEG marker");
            while(offset<body.length&&(body[offset]&255)==255)offset++;
            if(offset>=body.length)break;
            int marker=body[offset++]&255;
            if(marker==0||marker==216||marker==217)throw new IllegalArgumentException("Invalid JPEG marker");
            if(marker==1||(marker>=208&&marker<=215))continue;
            if(body.length-offset<2)throw new IllegalArgumentException("Truncated JPEG segment");
            int size=((body[offset]&255)<<8)|(body[offset+1]&255);
            if(size<2||size>body.length-offset)throw new IllegalArgumentException("Invalid JPEG segment size");
            boolean sof=marker>=192&&marker<=207&&marker!=196&&marker!=200&&marker!=204;
            if(sof) {
                if(size<8||info!=null)throw new IllegalArgumentException("Invalid JPEG dimensions");
                int height=((body[offset+3]&255)<<8)|(body[offset+4]&255);
                int width=((body[offset+5]&255)<<8)|(body[offset+6]&255);
                info=new Info(JPEG,width,height);
            }
            if(marker==218) {
                if(info==null)throw new IllegalArgumentException("Missing JPEG dimensions");
                return info; // Entropy stream is decoded/validated by the platform, after bounds checking.
            }
            offset+=size;
        }
        throw new IllegalArgumentException("Missing JPEG image scan");
    }
}
