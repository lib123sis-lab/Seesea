package org.fcitx.fcitx5.android;

import org.fcitx.fcitx5.android.data.pinyin.GamePackStore;
import org.junit.Test;
import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import static org.junit.Assert.*;

public class GamePackStoreTest {
    private GamePackStore.Definition definition(byte[] bytes) throws Exception {
        StringBuilder hash = new StringBuilder();
        for(byte b: MessageDigest.getInstance("SHA-256").digest(bytes)) hash.append(String.format("%02x", b & 255));
        return new GamePackStore.Definition("test-game", hash.toString(), bytes.length);
    }
    @Test public void installToggleAndRemovalPersistWithoutTouchingLearning() throws Exception {
        File dir=Files.createTempDirectory("pack-test").toFile();
        try {
            File personal=new File(dir,"my-learning.dict"); Files.write(personal.toPath(),new byte[]{99});
            byte[] bytes={1,2,3}; GamePackStore.Definition pack=definition(bytes);
            GamePackStore store=new GamePackStore(dir);
            assertFalse(store.state(pack).installed);
            store.install(pack,new ByteArrayInputStream(bytes),true);
            assertTrue(new GamePackStore(dir).state(pack).enabled);
            store.setEnabled(pack,false);
            assertFalse(new GamePackStore(dir).state(pack).enabled);
            store.setEnabled(pack,true);
            assertTrue(store.state(pack).enabled);
            store.remove(pack);
            assertFalse(store.state(pack).installed);
            assertArrayEquals(new byte[]{99},Files.readAllBytes(personal.toPath()));
        } finally { for(File f:dir.listFiles())f.delete();dir.delete(); }
    }
    @Test public void failedIntegrityCheckKeepsInstalledVersion() throws Exception {
        File dir=Files.createTempDirectory("pack-test").toFile();
        try {
            GamePackStore store=new GamePackStore(dir); byte[] old={1,2,3};
            store.install(definition(old),new ByteArrayInputStream(old),true);
            try {store.install(definition(new byte[]{4,5}),new ByteArrayInputStream(new byte[]{8,9}),true);fail("bad hash accepted");}
            catch(IOException expected) {}
            assertTrue(store.state(definition(old)).enabled);
            assertArrayEquals(old,Files.readAllBytes(new File(dir,"optional-game-test-game.dict").toPath()));
        } finally { for(File f:dir.listFiles())f.delete();dir.delete(); }
    }
    @Test public void registeredUpdateKeepsDisabledStateAndUnknownCollisionIsRefused() throws Exception {
        File dir=Files.createTempDirectory("pack-test").toFile();
        try {
            GamePackStore store=new GamePackStore(dir);byte[] old={1,2,3},next={4,5};
            store.install(definition(old),new ByteArrayInputStream(old),false);
            assertFalse(store.state(definition(next)).current);
            store.install(definition(next),new ByteArrayInputStream(next),store.state(definition(next)).enabled);
            assertTrue(store.state(definition(next)).current);assertFalse(store.state(definition(next)).enabled);
            Files.write(new File(dir,"optional-game-test-game.dict.disable").toPath(),new byte[]{7});
            try {store.remove(definition(next));fail("unknown content deleted");} catch(IOException expected) {}
            assertArrayEquals(new byte[]{7},Files.readAllBytes(new File(dir,"optional-game-test-game.dict.disable").toPath()));
        } finally { for(File f:dir.listFiles())f.delete();dir.delete(); }
    }
}
