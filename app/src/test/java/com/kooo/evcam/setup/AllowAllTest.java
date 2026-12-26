package com.kooo.evcam.setup;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class AllowAllTest {
    @Test public void onlyForAutoCamItself() {
        for (int api : new int[]{28, 30, 36}) for (String s : AllowAll.commands("com.github.autocam", 10, api, true)) {
            assertTrue(s, s.startsWith("pm grant --user 10 com.github.autocam android.permission.") || s.matches("appops set --user 10 com\\.github\\.autocam [A-Z_]+ allow")
                    || s.equals("dumpsys deviceidle whitelist +com.github.autocam"));
        }
    }

    @Test public void whatEachAndroidKnows() {
        List<String> ex5 = AllowAll.commands("a", 10, 30, false);
        assertTrue(ex5.contains("appops set --user 10 a MANAGE_EXTERNAL_STORAGE allow"));
        assertFalse(ex5.toString().contains("READ_LOGS") || ex5.toString().contains("POST_NOTIFICATIONS") || ex5.toString().contains("WRITE_EXTERNAL"));
        assertTrue(AllowAll.commands("a", 0, 28, false).toString().contains("WRITE_EXTERNAL_STORAGE"));
        assertTrue(AllowAll.commands("a", 0, 33, false).toString().contains("POST_NOTIFICATIONS"));
        List<String> log = AllowAll.commands("a", 0, 30, true);
        assertTrue(log.get(log.size() - 1).endsWith("READ_LOGS"));
    }

    @Test public void messagesReadBack() throws Exception {
        CarAdb.Message m = CarAdb.read(new DataInputStream(new ByteArrayInputStream(CarAdb.pack(CarAdb.WRTE, 7, 1, new byte[]{(byte) 200, 100}))));
        assertEquals(CarAdb.WRTE, m.command); assertEquals(7, m.arg0); assertEquals(1, m.arg1); assertEquals(2, m.data.length);
        try { CarAdb.read(new DataInputStream(new ByteArrayInputStream("HTTP/1.1 400 Bad Request, not ADB".getBytes(StandardCharsets.US_ASCII)))); fail(); } catch (IOException e) { assertEquals("not ADB", e.getMessage()); }
    }

    /** A pretend ADB: answers the greeting with "first", then runs one command and splits what it says in two. */
    private static int serve(int first) throws IOException {
        ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Thread t = new Thread(() -> {
            try (ServerSocket x = s; Socket c = x.accept()) {
                DataInputStream in = new DataInputStream(c.getInputStream());
                CarAdb.read(in);
                c.getOutputStream().write(CarAdb.pack(first, 1, 0, new byte[20]));
                if (first != CarAdb.CNXN) return;
                String command = new String(CarAdb.read(in).data, StandardCharsets.UTF_8);
                c.getOutputStream().write(CarAdb.pack(CarAdb.OKAY, 9, 1, new byte[0]));
                for (String part : new String[]{"did ", command.replace("\0", "")}) {
                    c.getOutputStream().write(CarAdb.pack(CarAdb.WRTE, 9, 1, part.getBytes(StandardCharsets.UTF_8)));
                    if (CarAdb.read(in).command != CarAdb.OKAY) return;
                }
                c.getOutputStream().write(CarAdb.pack(CarAdb.CLSE, 9, 1, new byte[0]));
                in.read();
            } catch (IOException ignored) { }
        });
        t.setDaemon(true); t.start();
        return s.getLocalPort();
    }

    @Test(timeout = 10_000) public void aCommand() throws Exception {
        try (CarAdb a = new CarAdb("127.0.0.1", serve(CarAdb.CNXN), 3000)) { assertEquals("did shell:ls", a.shell("ls", 3000)); }
    }

    @Test(timeout = 10_000) public void anAdbThatWantsAKeyIsLeftAlone() throws Exception {
        try { new CarAdb("127.0.0.1", serve(CarAdb.AUTH), 3000); fail(); } catch (CarAdb.WantsKey expected) { }
    }
}
