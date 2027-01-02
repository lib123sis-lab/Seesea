// SPDX-License-Identifier: LGPL-2.1-or-later
import java.io.*;
import java.util.concurrent.CancellationException;
import org.fcitx.fcitx5.android.input.handwriting.offline.BundledModelVerifier;

public final class BundledModelVerifierTest {
    static final String SHA="ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    static ByteArrayInputStream data(){return new ByteArrayInputStream(new byte[]{97,98,99});}
    static void reject(long size,String hash) throws Exception {
        try{BundledModelVerifier.inspect(data(),size,hash,()->false);throw new AssertionError("Invalid model accepted");}
        catch(IOException|IllegalArgumentException expected){}
    }
    public static void main(String[] args) throws Exception {
        if(args.length%3!=0)throw new IllegalArgumentException("Expected path/bytes/hash triples");
        for(int index=0;index<args.length;index+=3) {
            try(InputStream input=new FileInputStream(args[index])) {
                long bytes=BundledModelVerifier.inspect(input,Long.parseLong(args[index+1]),args[index+2],()->false);
                System.out.println("Actual bundled file verified: "+new File(args[index]).getName()+" bytes="+bytes);
            }
        }
        if(BundledModelVerifier.inspect(data(),3,SHA,()->false)!=3)throw new AssertionError();
        if(BundledModelVerifier.inspect(data(),3,null,()->false)!=3)throw new AssertionError();
        reject(2,SHA);reject(4,SHA);reject(0,SHA);reject(3,"00".repeat(32));reject(3,"bad");
        try{BundledModelVerifier.inspect(data(),3,SHA,()->true);throw new AssertionError();}catch(CancellationException expected){}
        Thread.currentThread().interrupt();
        try{BundledModelVerifier.inspect(data(),3,SHA,()->false);throw new AssertionError();}catch(CancellationException expected){}finally{Thread.interrupted();}
        try{BundledModelVerifier.inspect(new InputStream(){public int read(){return 0;}public int read(byte[] bytes){return 0;}},3,SHA,()->false);throw new AssertionError();}catch(IOException expected){}
        System.out.println("Bundled model verifier: exact bytes/hash, size-only, truncation, oversize, specification, cancellation/interruption, no-progress passed");
    }
}
