package expo.modules.sawafleetmap

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.core.app.ActivityCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.LatLng
import com.google.android.material.floatingactionbutton.FloatingActionButton

/**
 * Floating Action Toolbar for map controls
 * Provides expandable menu with location, map type, and zoom controls
 */
class FloatingActionToolbar(
    private val context: Context,
    private val googleMap: GoogleMap
) {
    companion object {
        private const val TAG = "FloatingActionToolbar"
        private const val ANIMATION_DURATION = 300L
        private const val DEFAULT_ZOOM = 15f
    }

    private var toolbarView: View? = null
    private var isExpanded = true
    
    // FAB references (no main toggler; always visible)
    private var fabLocation: FloatingActionButton? = null
    private var fabMapType: FloatingActionButton? = null
    private var fabZoomIn: FloatingActionButton? = null
    private var fabZoomOut: FloatingActionButton? = null
    
    // Location services
    private var fusedLocationClient: FusedLocationProviderClient? = null
    
    // Current map type
    private var currentMapType = GoogleMap.MAP_TYPE_NORMAL
    
    init {
        setupToolbar()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)
        Log.d(TAG, "FloatingActionToolbar initialized")
    }

    private fun setupToolbar() {
        val inflater = LayoutInflater.from(context)
        toolbarView = inflater.inflate(R.layout.floating_action_toolbar, null)
        
        // Get FAB references
        fabLocation = toolbarView?.findViewById(R.id.fab_location)
        fabMapType = toolbarView?.findViewById(R.id.fab_map_type)
        fabZoomIn = toolbarView?.findViewById(R.id.fab_zoom_in)
        fabZoomOut = toolbarView?.findViewById(R.id.fab_zoom_out)
        
        // Debug: Check if buttons were found
        Log.d(TAG, "🔍 FAB References - Location: ${fabLocation != null}, MapType: ${fabMapType != null}, ZoomIn: ${fabZoomIn != null}, ZoomOut: ${fabZoomOut != null}")
        
        // Ensure buttons are visible
        listOf(fabLocation, fabMapType, fabZoomIn, fabZoomOut).forEach { btn ->
            btn?.visibility = View.VISIBLE
            btn?.alpha = 1.0f
            Log.d(TAG, "✅ Button ${btn?.id} set to VISIBLE with alpha 1.0")
        }

        setupClickListeners()
        Log.d(TAG, "✅ Toolbar setup complete - all buttons should be visible")
    }

    private fun setupClickListeners() {
        // Location FAB - Center on user location
        fabLocation?.setOnClickListener {
            centerOnUserLocation()
        }
        
        // Map Type FAB - Cycle through map types
        fabMapType?.setOnClickListener {
            cycleMapType()
        }
        
        // Zoom In FAB
        fabZoomIn?.setOnClickListener {
            zoomIn()
        }
        
        // Zoom Out FAB
        fabZoomOut?.setOnClickListener {
            zoomOut()
        }
    }

    // No expand/collapse anymore; buttons always visible

    private fun centerOnUserLocation() {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ActivityCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Location permission not granted")
            // Fallback to default location (Kigali, Rwanda)
            val defaultLocation = LatLng(-1.9441, 30.0619)
            googleMap.animateCamera(
                CameraUpdateFactory.newLatLngZoom(defaultLocation, DEFAULT_ZOOM),
                1000,
                null
            )
            return
        }

        fusedLocationClient?.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
            ?.addOnSuccessListener { location ->
                if (location != null) {
                    val userLatLng = LatLng(location.latitude, location.longitude)
                    googleMap.animateCamera(
                        CameraUpdateFactory.newLatLngZoom(userLatLng, DEFAULT_ZOOM),
                        1000,
                        null
                    )
                    try { googleMap.isMyLocationEnabled = true } catch (_: Exception) {}
                    Log.d(TAG, "Centered on user location: ${location.latitude}, ${location.longitude}")
                } else {
                    Log.w(TAG, "User location not available")
                    // Fallback to default location
                    val defaultLocation = LatLng(-1.9441, 30.0619)
                    googleMap.animateCamera(
                        CameraUpdateFactory.newLatLngZoom(defaultLocation, DEFAULT_ZOOM),
                        1000,
                        null
                    )
                }
            }
            ?.addOnFailureListener { exception ->
                Log.e(TAG, "Failed to get user location: ${exception.message}")
                // Fallback to default location
                val defaultLocation = LatLng(-1.9441, 30.0619)
                googleMap.animateCamera(
                    CameraUpdateFactory.newLatLngZoom(defaultLocation, DEFAULT_ZOOM),
                    1000,
                    null
                )
            }
    }

    private fun cycleMapType() {
        currentMapType = if (currentMapType == GoogleMap.MAP_TYPE_NORMAL) {
            Log.d(TAG, "Switching to Hybrid view")
            GoogleMap.MAP_TYPE_HYBRID
        } else {
            Log.d(TAG, "Switching to Normal view")
            GoogleMap.MAP_TYPE_NORMAL
        }
        googleMap.mapType = currentMapType
    }

    private fun zoomIn() {
        val currentZoom = googleMap.cameraPosition.zoom
        googleMap.animateCamera(CameraUpdateFactory.zoomTo(currentZoom + 1f), 300, null)
        Log.d(TAG, "Zoomed in to: ${currentZoom + 1f}")
    }

    private fun zoomOut() {
        val currentZoom = googleMap.cameraPosition.zoom
        googleMap.animateCamera(CameraUpdateFactory.zoomTo(currentZoom - 1f), 300, null)
        Log.d(TAG, "Zoomed out to: ${currentZoom - 1f}")
    }

    fun getView(): View? = toolbarView

    fun cleanup() {
        toolbarView = null
        fabLocation = null
        fabMapType = null
        fabZoomIn = null
        fabZoomOut = null
        fusedLocationClient = null
        Log.d(TAG, "FloatingActionToolbar cleaned up")
    }
}
