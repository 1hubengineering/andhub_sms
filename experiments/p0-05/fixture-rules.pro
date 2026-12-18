# Ktor 3.6.2 IntelliJ debugger detection catches Throwable and falls back to false.
# These two JVM-only management types are absent on Android. Retest when upgrading Ktor.
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
