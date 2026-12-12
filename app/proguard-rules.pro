# WorkManager persists these names in queued requests across app upgrades.
-keep,allowoptimization class com.example.service.* extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# LiteRT-LM 0.20.0 calls these types and methods by name from liblitertlm_jni.
# BI's own GGUF and Rust JNI bindings are annotated with @Keep in Kotlin.
-keep class com.google.ai.edge.litertlm.BenchmarkInfo { *; }
-keep class com.google.ai.edge.litertlm.EmbeddingResponse { *; }
-keep class com.google.ai.edge.litertlm.LiteRtLmJniException { *; }
-keep class com.google.ai.edge.litertlm.InputData$* { *; }
-keep class com.google.ai.edge.litertlm.SamplerConfig { public *** get*(); }
-keep class com.google.ai.edge.litertlm.ThinkingConfig { public *** get*(); }
-keep class com.google.ai.edge.litertlm.RepetitionPenaltyConfig { public *** get*(); }
-keep class com.google.ai.edge.litertlm.NoRepeatNgramConfig { public *** get*(); }
-keep class com.google.ai.edge.litertlm.LiteRtLmJni$*Callback { *; }
-keepclassmembers class * implements com.google.ai.edge.litertlm.LiteRtLmJni$*Callback {
    public <methods>;
}

# OkHttp probes these optional JVM TLS providers. Android uses its platform TLS stack.
-dontwarn org.bouncycastle.jsse.BCSSLParameters
-dontwarn org.bouncycastle.jsse.BCSSLSocket
-dontwarn org.bouncycastle.jsse.provider.BouncyCastleJsseProvider
-dontwarn org.conscrypt.Conscrypt$Version
-dontwarn org.conscrypt.Conscrypt
-dontwarn org.conscrypt.ConscryptHostnameVerifier
-dontwarn org.openjsse.javax.net.ssl.SSLParameters
-dontwarn org.openjsse.javax.net.ssl.SSLSocket
-dontwarn org.openjsse.net.ssl.OpenJSSE
