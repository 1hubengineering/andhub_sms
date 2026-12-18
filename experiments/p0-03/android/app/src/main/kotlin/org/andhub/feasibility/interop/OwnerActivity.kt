package org.andhub.feasibility.interop

import android.util.Log
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import java.util.concurrent.atomic.AtomicBoolean

internal object OwnerEngine {
    val attached = AtomicBoolean(false)
}

class OwnerActivity : FlutterActivity() {
    override fun shouldDestroyEngineWithHost() = true

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        OwnerEngine.attached.set(true)
        Log.i("AndHubInterop", "ENGINE_ATTACHED")
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        val events = LabOwnerEvents(messenger)
        LabOwnerApi.setUp(messenger, object : LabOwnerApi {
            override fun inspect(simulateDenied: Boolean): LabCapability {
                if (simulateDenied) {
                    throw FlutterError("permission_denied", "Synthetic permission denial")
                }
                val capability = LabCapability(source = "kotlin", synthetic = true)
                events.observed(capability) { outcome ->
                    if (outcome.isFailure) Log.w("AndHubInterop", "OWNER_EVENT_FAILED")
                }
                return capability
            }

            override fun closeOwnerScreen() {
                window.decorView.post { finish() }
            }
        })
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        LabOwnerApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        super.cleanUpFlutterEngine(flutterEngine)
    }

    override fun onDestroy() {
        super.onDestroy()
        OwnerEngine.attached.set(false)
        Log.i("AndHubInterop", "ENGINE_DESTROYED")
    }
}
