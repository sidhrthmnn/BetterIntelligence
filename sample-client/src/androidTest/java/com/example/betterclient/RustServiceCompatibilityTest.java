package com.example.betterclient;

import android.content.*;
import android.net.Uri;
import android.os.*;
import androidx.test.platform.app.InstrumentationRegistry;
import com.example.ipc.ILocalAiCoreService;
import com.example.ipc.ILocalAiStreamCallback;
import org.junit.Test;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

/** Actual cross-UID contract test, without judging a small model's grammar. */
public class RustServiceCompatibilityTest {
    @Test public void approvedClientUsesExistingProviderAndBinderWithRustInternals() throws Exception {
        assertTrue(BuildConfig.BI_PACKAGE.endsWith(".validation"));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Uri uri = Uri.parse("content://" + BuildConfig.BI_PACKAGE + ".provider");
        Bundle status = context.getContentResolver().call(uri, "prepare_polish", null, null);
        for (int i = 0; i < 80; i++) {
            if (status != null && "READY".equals(status.getString("status"))) break;
            Thread.sleep(500);
            status = context.getContentResolver().call(uri, "status", null, null);
        }
        assertNotNull(status); assertEquals(status.toString(), "READY", status.getString("status"));
        assertEquals("RUST", status.getString("intelligence_engine"));
        Bundle polished = context.getContentResolver().call(uri, "polish", "i has two apples.", null);
        assertNotNull(polished); assertEquals(polished.toString(), "SUCCESS", polished.getString("status"));
        assertNotNull(polished.getString("text")); assertFalse(polished.getString("text").trim().isEmpty());
        CountDownLatch connected = new CountDownLatch(1);
        AtomicReference<ILocalAiCoreService> service = new AtomicReference<>();
        ServiceConnection connection = new ServiceConnection() {
            public void onServiceConnected(ComponentName name, IBinder binder) { service.set(ILocalAiCoreService.Stub.asInterface(binder)); connected.countDown(); }
            public void onServiceDisconnected(ComponentName name) { service.set(null); }
        };
        assertTrue(context.bindService(new Intent(BuildConfig.BI_PACKAGE + ".ACTION_BIND_AI_CORE").setPackage(BuildConfig.BI_PACKAGE), connection, Context.BIND_AUTO_CREATE));
        try {
            assertTrue(connected.await(10, TimeUnit.SECONDS));
            assertEquals("READY", service.get().getServiceStatus().getString("status"));
            Bundle result = service.get().polishText("the cat sit on a mat.");
            assertEquals(result.toString(), "SUCCESS", result.getString("status"));
            assertNotNull(result.getString("text")); assertFalse(result.getString("text").trim().isEmpty());
            CountDownLatch firstToken = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            CountDownLatch complete = new CountDownLatch(1);
            AtomicReference<String> streamError = new AtomicReference<>();
            ExecutorService worker = Executors.newSingleThreadExecutor();
            try {
                service.get().generateStream("Complete this sentence in a few words: The garden has", "", 0f, .9f, 12,
                    new ILocalAiStreamCallback.Stub() {
                        public void onToken(String token, int index) {
                            if (index != 0) return;
                            firstToken.countDown();
                            try { release.await(8, TimeUnit.SECONDS); }
                            catch (InterruptedException error) { Thread.currentThread().interrupt(); }
                        }
                        public void onComplete(String text, long duration, float speed, int prompt, int output) { complete.countDown(); }
                        public void onError(int code, String message) { streamError.set(code + " " + message); complete.countDown(); }
                    });
                assertTrue(firstToken.await(20, TimeUnit.SECONDS));
                Bundle available = service.get().getServiceStatus();
                assertEquals("READY", available.getString("status"));
                assertEquals("OTHER_REQUEST", available.getString("activity"));
                Future<Bundle> next = worker.submit(() -> context.getContentResolver().call(uri, "polish", "i have an apple", null));
                try { next.get(250, TimeUnit.MILLISECONDS); fail("Polish must wait for the in-flight stream"); }
                catch (TimeoutException expected) { /* Waiting as intended. */ }
                release.countDown();
                assertTrue(complete.await(20, TimeUnit.SECONDS));
                assertNull(streamError.get());
                Bundle queued = next.get(100, TimeUnit.SECONDS);
                assertNotNull(queued); assertEquals(queued.toString(), "SUCCESS", queued.getString("status"));
            } finally { release.countDown(); worker.shutdownNow(); }
        } finally { context.unbindService(connection); }
    }
}
