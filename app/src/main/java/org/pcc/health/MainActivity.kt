package org.pcc.health

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.health.connect.client.HealthConnectClient

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val status = TextView(this).apply { textSize = 20f }
        fun show(label: String, probe: () -> ProviderAvailability) {
            val result = inspectCapability(probe)
            status.text = "$label\n${result.availability.description}\nNo record access or upload."
        }
        layout.addView(status)
        for (availability in ProviderAvailability.entries) {
            layout.addView(Button(this).apply {
                text = "Simulate ${availability.name}"
                setOnClickListener { show("Synthetic fixture") { availability } }
            })
        }
        layout.addView(Button(this).apply {
            text = "Check SDK status (isolated emulator only)"
            setOnClickListener {
                show("SDK metadata only") {
                    when (HealthConnectClient.getSdkStatus(this@MainActivity)) {
                        HealthConnectClient.SDK_UNAVAILABLE -> ProviderAvailability.UNAVAILABLE
                        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> ProviderAvailability.UPDATE_REQUIRED
                        HealthConnectClient.SDK_AVAILABLE -> ProviderAvailability.AVAILABLE
                        else -> ProviderAvailability.UNKNOWN
                    }
                }
            }
        })
        show("Synthetic fixture") { ProviderAvailability.UNKNOWN }
        setContentView(layout)
    }
}
