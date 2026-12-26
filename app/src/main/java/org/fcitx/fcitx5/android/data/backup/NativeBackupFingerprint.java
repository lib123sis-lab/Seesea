/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.backup;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Locale;

/** Exact shipped dictionary/history engine identity; not an archive authenticity signature. */
public final class NativeBackupFingerprint {
    private NativeBackupFingerprint() { }
    // The converter now checks final stream writes. Its dictionary/history serialization is unchanged.
    private static final String BEFORE_WRITE_CHECKS = "f1f0263bd80779595adb611092918b6810d87dc69356f638b8d2eb6067daef26";
    private static final String WITH_WRITE_CHECKS = "05c559bdbd5cbc2285834d179e5a728a76aa0f7db2a48077dfbc6e85cb4f639c";
    public static void requireCompatible(String recorded, String current) throws IOException {
        if (BEFORE_WRITE_CHECKS.equals(recorded) && WITH_WRITE_CHECKS.equals(current)) return;
        if(recorded==null||current==null||!recorded.matches("[a-f0-9]{64}")||!recorded.equals(current))
            throw new IOException("备份缺少相同原生引擎标识，二进制学习文件暂只能预览；请使用当前版本重新导出");
    }
    public static String compute(File directory) throws IOException {
        try {
            MessageDigest combined=MessageDigest.getInstance("SHA-256");
            for(String name:new String[]{"libIMECore.so","libIMEPinyin.so","libpinyin.so","libnative-lib.so"}) {
                File file=new File(directory,name).getAbsoluteFile();
                if(!file.equals(file.getCanonicalFile())||!file.isFile())throw new IOException("原生兼容标识不可读取");
                long size=file.length(),modified=file.lastModified(),read=0;
                if(size<=0||size>512L*1024*1024)throw new IOException("原生兼容组件大小异常");
                MessageDigest component=MessageDigest.getInstance("SHA-256");
                try(InputStream input=new FileInputStream(file)) {
                    byte[] buffer=new byte[65536];
                    for(int n;(n=input.read(buffer))!=-1;) {
                        if(n==0)continue;
                        if(n>size-read)throw new IOException("原生兼容组件发生变化");
                        component.update(buffer,0,n);read+=n;
                    }
                }
                if(read!=size||file.length()!=size||file.lastModified()!=modified)throw new IOException("原生兼容组件发生变化");
                combined.update(name.getBytes(StandardCharsets.US_ASCII));combined.update((byte)0);
                combined.update(component.digest());
            }
            StringBuilder hex=new StringBuilder();
            for(byte b:combined.digest())hex.append(String.format(Locale.ROOT,"%02x",b&255));
            return hex.toString();
        } catch(NoSuchAlgorithmException impossible){throw new IOException(impossible);}
    }
}
