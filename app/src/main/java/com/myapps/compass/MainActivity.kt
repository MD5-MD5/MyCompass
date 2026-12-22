package com.myapps.compass

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import java.util.Locale
import kotlin.math.sqrt

class MainActivity : AppCompatActivity(), SensorEventListener, LocationListener {

    private lateinit var sensorManager: SensorManager
    private lateinit var locationManager: LocationManager

    private var rotationVectorSensor: Sensor? = null
    private var accelerometerSensor: Sensor? = null
    private var magnetometerSensor: Sensor? = null

    private lateinit var tvDegrees: TextView
    private lateinit var tvCardinalShort: TextView
    private lateinit var tvCardinalFull: TextView
    private lateinit var tvCalibrateBanner: TextView
    private lateinit var compassView: CompassView
    private lateinit var btnNorthMode: TextView
    private lateinit var btnAccuracy: TextView

    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private val lastAccel = FloatArray(3)
    private val lastMag = FloatArray(3)
    private var hasAccel = false
    private var hasMag = false

    private var smoothSin = 0.0
    private var smoothCos = 1.0
    private var hasReading = false

    private var useTrueNorth = true
    private var declinationDegrees = 0f
    private var hasDeclination = false

    private var magAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH
    private var magneticFieldStrengthUt = 45f

    companion object {
        private const val REQ_LOCATION = 1001
        private const val SMOOTHING_ALPHA = 0.15
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        tvDegrees = findViewById(R.id.tvDegrees)
        tvCardinalShort = findViewById(R.id.tvCardinalShort)
        tvCardinalFull = findViewById(R.id.tvCardinalFull)
        tvCalibrateBanner = findViewById(R.id.tvCalibrateBanner)
        compassView = findViewById(R.id.compassView)
        btnNorthMode = findViewById(R.id.btnNorthMode)
        btnAccuracy = findViewById(R.id.btnAccuracy)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        rotationVectorSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        accelerometerSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        magnetometerSensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        btnNorthMode.setOnClickListener {
            useTrueNorth = !useTrueNorth
            if (useTrueNorth && !hasLocationPermission()) {
                requestLocationPermission()
            } else if (useTrueNorth) {
                fetchLocationForDeclination()
            }
            updateNorthModePill()
        }

        btnAccuracy.setOnClickListener {
            showAccuracyDialog()
        }

        if (rotationVectorSensor == null && (accelerometerSensor == null || magnetometerSensor == null)) {
            tvCardinalFull.text = getString(R.string.no_sensor_error)
        }

        if (hasLocationPermission()) {
            fetchLocationForDeclination()
        } else {
            requestLocationPermission()
        }

        updateNorthModePill()
        updateAccuracyUi()
    }

    override fun onResume() {
        super.onResume()
        if (rotationVectorSensor != null) {
            sensorManager.registerListener(this, rotationVectorSensor, SensorManager.SENSOR_DELAY_UI)
        } else if (accelerometerSensor != null) {
            sensorManager.registerListener(this, accelerometerSensor, SensorManager.SENSOR_DELAY_UI)
        }
        // Always listen to magnetometer for field strength & calibration accuracy
        magnetometerSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
        stopLocationUpdates()
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                SensorManager.getOrientation(rotationMatrix, orientationAngles)
                processOrientation(orientationAngles)
            }
            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, lastAccel, 0, 3)
                hasAccel = true
                if (rotationVectorSensor == null && hasMag) {
                    if (SensorManager.getRotationMatrix(rotationMatrix, null, lastAccel, lastMag)) {
                        SensorManager.getOrientation(rotationMatrix, orientationAngles)
                        processOrientation(orientationAngles)
                    }
                }
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(event.values, 0, lastMag, 0, 3)
                hasMag = true
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                magneticFieldStrengthUt = sqrt(x * x + y * y + z * z)
                updateAccuracyUi()

                if (rotationVectorSensor == null && hasAccel) {
                    if (SensorManager.getRotationMatrix(rotationMatrix, null, lastAccel, lastMag)) {
                        SensorManager.getOrientation(rotationMatrix, orientationAngles)
                        processOrientation(orientationAngles)
                    }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD || sensor?.type == Sensor.TYPE_ROTATION_VECTOR) {
            magAccuracy = accuracy
            updateAccuracyUi()
        }
    }

    private fun processOrientation(angles: FloatArray) {
        val rawAzimuthDeg = ((Math.toDegrees(angles[0].toDouble()) + 360.0) % 360.0)
        val pitchDeg = Math.toDegrees(angles[1].toDouble()).toFloat()
        val rollDeg = Math.toDegrees(angles[2].toDouble()).toFloat()

        // Circular exponential moving average to prevent 359 -> 0 jump
        val rad = Math.toRadians(rawAzimuthDeg)
        if (!hasReading) {
            smoothSin = sin(rad)
            smoothCos = cos(rad)
            hasReading = true
        } else {
            smoothSin += SMOOTHING_ALPHA * (sin(rad) - smoothSin)
            smoothCos += SMOOTHING_ALPHA * (cos(rad) - smoothCos)
        }

        val smoothedMagnetic = ((Math.toDegrees(atan2(smoothSin, smoothCos)) + 360.0) % 360.0).toFloat()
        val offset = if (useTrueNorth && hasDeclination) declinationDegrees else 0f
        val displayAzimuth = ((smoothedMagnetic + offset) % 360f + 360f) % 360f

        val roundedDeg = displayAzimuth.roundToInt() % 360
        tvDegrees.text = "$roundedDeg°"

        val (shortName, fullName) = getDirectionLabels(displayAzimuth)
        tvCardinalShort.text = shortName
        tvCardinalFull.text = fullName

        compassView.updateOrientation(displayAzimuth, pitchDeg, rollDeg)
    }

    private fun getDirectionLabels(degrees: Float): Pair<String, String> {
        val index = (((degrees + 11.25f) % 360f) / 22.5f).toInt().coerceIn(0, 15)
        return when (index) {
            0 -> "N" to "North"
            1 -> "NNE" to "North-Northeast"
            2 -> "NE" to "Northeast"
            3 -> "ENE" to "East-Northeast"
            4 -> "E" to "East"
            5 -> "ESE" to "East-Southeast"
            6 -> "SE" to "Southeast"
            7 -> "SSE" to "South-Southeast"
            8 -> "S" to "South"
            9 -> "SSW" to "South-Southwest"
            10 -> "SW" to "Southwest"
            11 -> "WSW" to "West-Southwest"
            12 -> "W" to "West"
            13 -> "WNW" to "West-Northwest"
            14 -> "NW" to "Northwest"
            else -> "NNW" to "North-Northwest"
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun requestLocationPermission() {
        ActivityCompat.requestPermissions(
            this,
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ),
            REQ_LOCATION
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOCATION) {
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
                useTrueNorth = true
                fetchLocationForDeclination()
            } else {
                useTrueNorth = false
            }
            updateNorthModePill()
        }
    }

    private fun fetchLocationForDeclination() {
        if (!hasLocationPermission()) return
        try {
            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            var bestLocation: Location? = null
            for (provider in providers) {
                if (locationManager.isProviderEnabled(provider)) {
                    val loc = locationManager.getLastKnownLocation(provider)
                    if (loc != null && (bestLocation == null || loc.time > bestLocation.time)) {
                        bestLocation = loc
                    }
                }
            }
            bestLocation?.let { applyLocationDeclination(it) }

            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 100f, this)
            } else if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 100f, this)
            }
        } catch (_: SecurityException) {
            useTrueNorth = false
            updateNorthModePill()
        }
    }

    private fun stopLocationUpdates() {
        try {
            locationManager.removeUpdates(this)
        } catch (_: Exception) {
        }
    }

    override fun onLocationChanged(location: Location) {
        applyLocationDeclination(location)
        stopLocationUpdates()
    }

    override fun onProviderEnabled(provider: String) {}

    override fun onProviderDisabled(provider: String) {}

    private fun applyLocationDeclination(location: Location) {
        val geoField = GeomagneticField(
            location.latitude.toFloat(),
            location.longitude.toFloat(),
            location.altitude.toFloat(),
            System.currentTimeMillis()
        )
        declinationDegrees = geoField.declination
        hasDeclination = true
        updateNorthModePill()
    }

    private fun updateNorthModePill() {
        if (useTrueNorth) {
            btnNorthMode.text = if (hasDeclination) {
                val sign = if (declinationDegrees >= 0f) "+" else ""
                String.format(Locale.getDefault(), "True North (%s%.1f°)", sign, declinationDegrees)
            } else {
                "True North"
            }
            btnNorthMode.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        } else {
            btnNorthMode.text = getString(R.string.magnetic_north)
            btnNorthMode.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        }
    }

    private fun updateAccuracyUi() {
        val interference = magneticFieldStrengthUt > 80f || magneticFieldStrengthUt < 15f
        when {
            interference || magAccuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW -> {
                btnAccuracy.text = getString(R.string.accuracy_low)
                btnAccuracy.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
                tvCalibrateBanner.visibility = View.VISIBLE
            }
            magAccuracy == SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> {
                btnAccuracy.text = getString(R.string.accuracy_medium)
                btnAccuracy.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
                tvCalibrateBanner.visibility = View.INVISIBLE
            }
            else -> {
                btnAccuracy.text = getString(R.string.accuracy_high)
                btnAccuracy.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
                tvCalibrateBanner.visibility = View.INVISIBLE
            }
        }
    }

    private fun showAccuracyDialog() {
        val statusText = when {
            magneticFieldStrengthUt > 80f -> "Strong magnetic interference detected nearby (such as metal, magnets, or electronics)."
            magneticFieldStrengthUt < 15f -> "Weak magnetic signal detected."
            magAccuracy == SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "Compass sensor is well calibrated."
            magAccuracy == SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "Compass accuracy is moderate."
            else -> "Compass needs calibration."
        }
        val fieldText = String.format(Locale.getDefault(), "Magnetic field: %.0f µT (normal is 25–65 µT)", magneticFieldStrengthUt)
        val tipText = "To calibrate, hold your phone away from metal or magnets and wave it in a slow figure-8 motion a few times. Keep the center dot green for the most accurate reading."

        AlertDialog.Builder(this)
            .setTitle("Compass Accuracy")
            .setMessage("$statusText\n\n$fieldText\n\n$tipText")
            .setPositiveButton("OK", null)
            .show()
    }
}
