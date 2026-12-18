// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.io.*;
import java.security.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** Bounded streaming verification only; never creates or deletes model files. */
public final class BundledModelVerifier {
    private BundledModelVerifier() {}
    public static long inspect(InputStream input,long expectedBytes,String expectedSha,BooleanSupplier cancelled) throws IOException {
        if(expectedBytes<=0 || expectedSha!=null && !expectedSha.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Invalid model specification");
        final MessageDigest digest;
        try {digest=expectedSha==null ? null : MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException error){throw new IllegalStateException(error);}
        byte[] buffer=new byte[65536];long bytes=0;
        for(;;) {
            if(cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())throw new CancellationException("Model inspection cancelled");
            int count=input.read(buffer);if(count<0)break;
            if(count==0)throw new IOException("Model stream made no progress");
            if(count>expectedBytes-bytes)throw new IOException("Model size exceeds catalogue");
            bytes+=count;if(digest!=null)digest.update(buffer,0,count);
        }
        if(bytes!=expectedBytes)throw new IOException("Model size differs from catalogue");
        if(digest!=null) {
            StringBuilder actual=new StringBuilder();
            for(byte value:digest.digest())actual.append(String.format(java.util.Locale.ROOT,"%02x",value&255));
            if(!actual.toString().equals(expectedSha))throw new IOException("Model SHA-256 differs from catalogue");
        }
        return bytes;
    }
}
