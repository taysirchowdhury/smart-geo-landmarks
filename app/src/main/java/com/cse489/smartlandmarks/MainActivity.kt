package com.cse489.smartlandmarks

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.content.res.ColorStateList
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomsheet.BottomSheetDialog
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import com.google.android.material.textfield.TextInputLayout
import java.io.File
import android.os.Bundle
import android.os.CancellationSignal
import kotlin.coroutines.resume
import android.view.View
import android.view.MotionEvent
import android.view.InputDevice
import android.graphics.drawable.RippleDrawable
import android.widget.*
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import org.osmdroid.views.MapView
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.overlay.Marker
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private val repo get() = (application as LandmarksApp).repository
    private lateinit var content: FrameLayout
    private lateinit var nav: BottomNavigationView
    private lateinit var status: TextView
    private lateinit var map: MapView
    private lateinit var landmarkAdapter: LandmarkAdapter
    private lateinit var listSummary: TextView
    private lateinit var scoreInput: EditText
    private lateinit var sortInput: Spinner
    private lateinit var addForm: LinearLayout
    private lateinit var saveButton: MaterialButton
    private lateinit var chooseButton: MaterialButton
    private lateinit var cameraButton: MaterialButton
    private lateinit var removeButton: MaterialButton
    private lateinit var imageInfo: TextView
    private lateinit var formProgress: ProgressBar
    private lateinit var operations: ScreenOperations
    private var userLocation: GeoPoint? = null
    private var photoBusy = false
    private var captureName: String? = null
    private lateinit var historyRows: LinearLayout
    private lateinit var addPage: View
    private lateinit var managePage: LinearLayout
    private lateinit var addSectionButton: MaterialButton
    private lateinit var manageSectionButton: MaterialButton
    private lateinit var activeSectionButton: MaterialButton
    private lateinit var deletedSectionButton: MaterialButton
    private lateinit var manageSummary: TextView
    private lateinit var manageAdapter: ManageAdapter
    private var showingManage = false
    private var showingDeleted = false
    private lateinit var titleInput: EditText
    private lateinit var latInput: EditText
    private lateinit var lonInput: EditText
    private lateinit var imagePreview: ImageView
    private var photo: File? = null
    private var photoMime: String? = null
    private var landmarks = emptyList<Landmark>()
    private var visits = emptyList<Visit>()
    private var deleted = emptyList<DeletedLandmark>()
    private var minimum: Double? = null
    private var descending = true
    private var currentTab = R.id.nav_map
    private var refreshing = false
    private var refreshAgain = false
    private var addGpsRequested = false
    private var locationAction: ((Location) -> Unit)? = null
    private var locationJob: Job? = null
    private var locationRequiresGps = false
    private lateinit var gpsButton: MaterialButton
    private val screens = mutableMapOf<Int, View>()
    private val markerIcons = mutableMapOf<Int, BitmapDrawable>()
    private val green = Color.rgb(23,107,96)
    private val dark = Color.rgb(24,51,45)
    private val muted = Color.rgb(70,102,94)
    private val low = Color.rgb(181,59,55)
    private val mid = Color.rgb(188,116,20)
    private val high = Color.rgb(23,130,84)
    private val photoPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) importPhoto(uri, null)
    }
    private val camera = registerForActivityResult(object : ActivityResultContracts.TakePicture() {
        override fun createIntent(context: android.content.Context, input: Uri): android.content.Intent =
            super.createIntent(context,input).apply {
                clipData=android.content.ClipData.newRawUri("Landmark photograph",input)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
    }) { ok ->
        val file = captureName?.let { PhotoFiles.captureFile(this, it) }
        captureName = null
        if (file != null) {
            runCatching { revokeUriPermission(FileProvider.getUriForFile(this,"$packageName.photos",file),android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            if (ok) importPhoto(null, file) else file.delete()
        }
    }

    private val permission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (locationAction != null) {
            if (hasLocation()) fetchLocation()
            else {
                finishLocationRequest()
                message("Location permission denied. Allow location in app settings, then retry.")
            }
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        operations = ViewModelProvider(this)[ScreenOperations::class.java]
        contentResolver.persistedUriPermissions.forEach { permission -> runCatching { if (permission.isReadPermission) contentResolver.releasePersistableUriPermission(permission.uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        minimum = savedInstanceState?.let { if (it.containsKey("minimum")) it.getDouble("minimum") else null }
        descending = savedInstanceState?.getBoolean("descending", true) ?: true
        captureName = savedInstanceState?.getString("capture")
        showingManage = savedInstanceState?.getBoolean("showingManage") ?: false
        showingDeleted = savedInstanceState?.getBoolean("showingDeleted") ?: false
        content = findViewById(R.id.content); nav = findViewById(R.id.navigation); status = findViewById(R.id.status)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        val refreshItem = toolbar.menu.add("Refresh").apply { setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM) }
        toolbar.setOnMenuItemClickListener { if (it === refreshItem) refresh(manual = true); true }
        screens[R.id.nav_map] = makeMap()
        screens[R.id.nav_landmarks] = makeList()
        screens[R.id.nav_activity] = makeActivity()
        screens[R.id.nav_add] = makeAdd()
        screens.values.forEach { content.addView(it, FrameLayout.LayoutParams(-1,-1)) }
        val navColors = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(green, muted))
        nav.itemIconTintList = navColors; nav.itemTextColor = navColors
        nav.itemActiveIndicatorColor = ColorStateList.valueOf(Color.rgb(218,237,229))
        nav.setOnItemSelectedListener { switchTo(it.itemId); true }
        addGpsRequested = savedInstanceState?.getBoolean("addGpsRequested") ?: false
        currentTab = savedInstanceState?.getInt("tab", R.id.nav_map) ?: R.id.nav_map
        titleInput.setText(savedInstanceState?.getString("title")); latInput.setText(savedInstanceState?.getString("lat")); lonInput.setText(savedInstanceState?.getString("lon"))
        savedInstanceState?.getString("photo")?.let { name -> photo = PhotoFiles.draftFile(this, name)?.takeIf { it.isFile }; photoMime = savedInstanceState.getString("photoMime") }
        updatePhotoUi()
        savedInstanceState?.let { state ->
            if (state.containsKey("mapLat")) {
                map.controller.setCenter(GeoPoint(state.getDouble("mapLat"), state.getDouble("mapLon")))
                map.controller.setZoom(state.getDouble("mapZoom"))
            }
        }
        scoreInput.setText(savedInstanceState?.getString("scoreDraft") ?: minimum?.toString().orEmpty())
        sortInput.setSelection(if (descending) 0 else 1)
        nav.selectedItemId = currentTab; switchTo(currentTab)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { operations.state.collect { state ->
            updateFormEnabled()
            if (state is ScreenOperations.State.Finished) {
                if (state.success && state.clearForm) { titleInput.text.clear(); latInput.text.clear(); lonInput.text.clear(); clearPhoto(); addGpsRequested = false }
                message(state.message)
                operations.consume(state)
                refresh()
            }
        } } }
        lifecycleScope.launch { repo.syncState.collect { renderSyncStatus() } }
        lifecycleScope.launch { repo.imageRevision.collect {
            renderLandmarks(); renderMarkers()
            // Rebind visible management thumbnails when background image caching finishes.
            if (::manageAdapter.isInitialized && !showingDeleted) {
                manageAdapter.notifyItemRangeChanged(0,manageAdapter.itemCount)
            }
        } }

        lifecycleScope.launch { repo.db.landmarks().observe().collect { landmarks = it; renderSyncStatus(); renderMarkers(); renderManagement() } }
        lifecycleScope.launch { repo.db.visits().observe().collect { records ->
            val previous = visits.associateBy { it.localId }
            records.filter { previous[it.localId]?.state in listOf("queued", "submitting", "pending") && it.state in listOf("done", "failed", "uncertain") }.forEach {
                message(if (it.state == "done") "Visit recorded · ${distance(it.distance)}" else it.message ?: "Visit failed.")
            }
            visits = records; renderHistory(); renderLandmarks()
        } }
        lifecycleScope.launch { repo.db.deleted().observe().collect { deleted = it; renderManagement() } }
        // Always open the Map and navigation, including on an unconfigured device.
        status.setOnClickListener { refresh(manual = true) }
        lifecycleScope.launch { repo.recover() }
        refresh()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState); outState.putInt("tab", currentTab); outState.putBoolean("addGpsRequested", addGpsRequested)
        outState.putString("title", titleInput.text.toString()); outState.putString("lat", latInput.text.toString()); outState.putString("lon", lonInput.text.toString()); outState.putString("photo", photo?.name); outState.putString("photoMime", photoMime)
        outState.putString("capture", captureName)
        outState.putBoolean("showingManage", showingManage); outState.putBoolean("showingDeleted", showingDeleted)
        minimum?.let { outState.putDouble("minimum", it) }; outState.putBoolean("descending", descending); outState.putString("scoreDraft", scoreInput.text.toString())
        outState.putDouble("mapLat", map.mapCenter.latitude); outState.putDouble("mapLon", map.mapCenter.longitude); outState.putDouble("mapZoom", map.zoomLevelDouble)
    }
    private fun connectionRequired(): String = "Online features are unavailable. Please contact support."

    private fun switchTo(id: Int) {
        val screen = screens[id] ?: return
        currentTab = id
        screens.values.forEach { it.visibility = if (it === screen) View.VISIBLE else View.GONE }
        maybeRequestAddGps()
    }
    private fun maybeRequestAddGps() {
        if (currentTab == R.id.nav_add && !showingManage && !operations.busy && !addGpsRequested && locationAction == null && latInput.text.isBlank() && lonInput.text.isBlank()) {
            addGpsRequested = true
            currentLocation { loc -> latInput.setText(loc.latitude.toString()); lonInput.setText(loc.longitude.toString()) }
        }
    }
    private fun refresh(manual: Boolean = false) {
        if (refreshing) { refreshAgain = true; return }
        refreshing = true; renderSyncStatus()
        lifecycleScope.launch {
            try {
                val skipped = repo.refresh()
                if (manual) message(if (skipped == 0) "Landmarks updated." else "Landmarks updated. $skipped unavailable due to incomplete data.")
                // Recovery errors must not incorrectly mark an already committed snapshot as stale.
                try { repo.recover() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { android.util.Log.w("LandmarkSync", "Visit recovery deferred") }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (manual) message(friendlyError(e)) }
            finally {
                refreshing = false
                if (!isDestroyed) renderSyncStatus()
                if (refreshAgain && !isDestroyed) { refreshAgain = false; refresh() }
            }
        }
    }
    private fun renderSyncStatus() {
        val text = if (refreshing) "Refreshing landmarks…" else when (val sync = repo.syncState.value) {
            is LandmarkSyncState.Failed -> if (landmarks.isEmpty()) sync.message else "Showing saved landmarks. ${sync.message}"
            // A partial but successfully committed response is not a connection failure.
            is LandmarkSyncState.Fresh, LandmarkSyncState.Idle -> null
        }
        status.text = text.orEmpty(); status.visibility = if (text == null) View.GONE else View.VISIBLE
        if (::listSummary.isInitialized) renderLandmarks()
    }
    private fun makeMap(): View {
        val root = column()
        map = MapView(this).apply {
            setTileSource(TileSourceFactory.MAPNIK); setMultiTouchControls(true)
            // The accessible custom zoom buttons are the only visible zoom controls.
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            setMinZoomLevel(4.0); setMaxZoomLevel(19.0); setDestroyMode(false)
            controller.setZoom(7.5); controller.setCenter(GeoPoint(23.685,90.3563))
        }
        val mapFrame = FrameLayout(this)
        mapFrame.addView(map, FrameLayout.LayoutParams(-1,-1))
        val controls = column().apply { setPadding(dp(8),dp(8),dp(8),dp(8)) }
        controls.addView(mapControl(R.drawable.ic_map_location, "My location") {
            if (locationAction == null && !operations.busy) {
                // Do not show a previous position as the result of a new request.
                userLocation = null; renderMarkers()
                currentLocation(requireGps = true) { loc ->
                    val point = GeoPoint(loc.latitude,loc.longitude)
                    userLocation = point; renderMarkers(); map.controller.setZoom(15.0); map.controller.animateTo(point)
                }
            } else message("Please wait until the current operation finishes.")
        })
        controls.addView(mapControl(R.drawable.ic_map_country, "Return to Bangladesh") {
            map.controller.setZoom(7.5); map.controller.animateTo(GeoPoint(23.685,90.3563))
        })
        controls.addView(mapControl(R.drawable.ic_map_plus, "Zoom in") { changeMapZoom(1.0) })
        controls.addView(mapControl(R.drawable.ic_map_minus, "Zoom out") { changeMapZoom(-1.0) })
        // Mouse wheels and touchpads that Android receives as pointer-scroll events.
        map.setOnGenericMotionListener { _, event ->
            val delta = pointerScroll(event)
            if (delta == 0f) false else { changeMapZoom(delta.toDouble().coerceIn(-2.0,2.0)); true }
        }
        mapFrame.addView(controls, FrameLayout.LayoutParams(-2,-2,android.view.Gravity.TOP or android.view.Gravity.END))
        root.addView(mapFrame, LinearLayout.LayoutParams(-1,0,1f))
        root.addView(label("© OpenStreetMap contributors", 12, muted).apply { setPadding(dp(12),dp(4),dp(12),0) })
        val legend = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(12),dp(4),dp(12),dp(8)) }
        listOf("● Low" to low, "● Medium" to mid, "● High" to high, "● You" to Color.rgb(45,103,186)).forEach { (text,color) -> legend.addView(label(text,12,color,true),LinearLayout.LayoutParams(0,-2,1f)) }
        root.addView(legend)
        root.addView(label("Colors show relative scores among available landmarks.",12,muted).apply { setPadding(dp(12),0,dp(12),dp(6)) })
        return root
    }
    private fun renderMarkers() {
        map.overlays.clear()
        val min = landmarks.minOfOrNull { it.score } ?: 0.0
        val max = landmarks.maxOfOrNull { it.score } ?: min
        landmarks.forEach { item ->
            val color = when (relativeScoreBand(item.score,min,max)) { ScoreBand.LOW -> low; ScoreBand.MEDIUM -> mid; ScoreBand.HIGH -> high }
            val marker = Marker(map).apply {
                position = GeoPoint(item.lat,item.lon); title = item.title
                icon = markerIcon(color).constantState?.newDrawable(resources)?.mutate() ?: markerIcon(color); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                setOnMarkerClickListener { _, _ -> map.controller.animateTo(position); showDetails(item); true }
            }
            map.overlays.add(marker)
        }
        userLocation?.let { point -> map.overlays.add(Marker(map).apply {
            position = point; title = "Last GPS fix (refresh using location control)"; icon = markerIcon(Color.rgb(45,103,186)).constantState?.newDrawable(resources)?.mutate() ?: markerIcon(Color.rgb(45,103,186)); setAnchor(Marker.ANCHOR_CENTER,Marker.ANCHOR_BOTTOM)
        }) }
        map.invalidate()
    }
    private fun markerIcon(color: Int): BitmapDrawable = markerIcons.getOrPut(color) {
        val size = dp(36); val bitmap = Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap); val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val x = size/2f; val r = size*0.31f; val y = size*0.35f
        canvas.drawPath(Path().apply { moveTo(x-r,y); lineTo(x,size.toFloat()); lineTo(x+r,y); close() },p)
        canvas.drawCircle(x,y,r,p); p.color = Color.WHITE; canvas.drawCircle(x,y,r*0.37f,p)
        BitmapDrawable(resources,bitmap)
    }
    private fun makeList(): View {
        val root = column().apply { isFocusableInTouchMode = true }; val controls = column().apply { setPadding(dp(16),dp(10),dp(16),dp(6)) }
        controls.addView(label("Explore landmarks",24,dark,true))
        scoreInput = field("Minimum score", coordinateType())
        sortInput = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Highest score first","Lowest score first")); minimumHeight = dp(48) }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(button("Apply filter") {
            val raw = scoreInput.text.toString().trim(); val value = raw.toDoubleOrNull()
            if (raw.isNotEmpty() && (value == null || !value.isFinite())) { scoreInput.error = "Enter a valid score" } else { minimum = value; renderLandmarks() }
        },LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(8) })
        buttons.addView(button("Reset") { scoreInput.text.clear(); minimum = null; sortInput.setSelection(0); descending = true; renderLandmarks() },LinearLayout.LayoutParams(0,-2,1f))
        controls.addView(outlined(scoreInput,"Enter minimum score"))
        controls.addView(sortInput); controls.addView(buttons)
        listSummary = label("",14,muted); controls.addView(listSummary); root.addView(controls)
        landmarkAdapter = LandmarkAdapter()
        val list = RecyclerView(this).apply { layoutManager = LinearLayoutManager(this@MainActivity); adapter = landmarkAdapter; setPadding(dp(16),dp(4),dp(16),dp(16)); clipToPadding=false }
        enablePointerScroll(list) { pixels ->
            if (list.canScrollVertically(if (pixels > 0) 1 else -1)) { list.scrollBy(0,pixels); true } else false
        }
        root.addView(list, LinearLayout.LayoutParams(-1,0,1f))
        root.requestFocus()
        sortInput.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) {}
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { descending = position == 0; renderLandmarks() }
        }
        return root
    }
    private inner class LandmarkHolder(val row: LinearLayout) : RecyclerView.ViewHolder(row) { var image: ImageView? = null }
    private inner class LandmarkAdapter : ListAdapter<Landmark, LandmarkHolder>(object : DiffUtil.ItemCallback<Landmark>() {
        override fun areItemsTheSame(oldItem: Landmark, newItem: Landmark) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: Landmark, newItem: Landmark) = oldItem == newItem
    }) {
        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): LandmarkHolder = LandmarkHolder(card().apply { layoutParams = RecyclerView.LayoutParams(-1,-2).apply { bottomMargin=dp(10) } })
        override fun onBindViewHolder(holder: LandmarkHolder, position: Int) {
            val item = getItem(position); val card = holder.row; holder.image?.let { Glide.with(this@MainActivity).clear(it) }; card.removeAllViews()
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
            val image = ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = rounded(Color.rgb(228,237,232),8); contentDescription = item.title }
            holder.image = image; row.addView(image, LinearLayout.LayoutParams(dp(90),dp(84)).apply { marginEnd = dp(12) }); loadImage(item,image)
            val info = column(); info.addView(label(item.title,17,dark,true)); info.addView(label("Score  ${formatServerScore(item.score)}",15,green,true)); info.addView(label("${item.visitCount} visits",13,muted))
            row.addView(info, LinearLayout.LayoutParams(0,-2,1f)); card.addView(row)
            val actions = LinearLayout(this@MainActivity)
            actions.addView(button("Details") { showDetails(item) },LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(8) })
            actions.addView(button(if (visitInProgress(item.id)) "In progress" else "Visit") { beginVisit(item) }.apply { isEnabled = !visitInProgress(item.id) },LinearLayout.LayoutParams(0,-2,1f)); card.addView(actions)
        }
        override fun onViewRecycled(holder: LandmarkHolder) { holder.image?.let { Glide.with(applicationContext).clear(it) }; holder.image=null; holder.row.removeAllViews(); super.onViewRecycled(holder) }
    }
    private fun renderLandmarks() {
        if (!::landmarkAdapter.isInitialized) return
        val items = filterLandmarks(landmarks,minimum,descending)
        val summary = when { landmarks.isEmpty() && refreshing -> "Loading landmarks…"; landmarks.isEmpty() && repo.syncState.value is LandmarkSyncState.Failed -> "No saved landmarks. Refresh when online."; landmarks.isEmpty() -> "No landmarks available yet."; items.isEmpty() -> "No landmarks match the filter."; else -> "${items.size} of ${landmarks.size} landmarks" }
        listSummary.text = when (val sync = repo.syncState.value) {
            is LandmarkSyncState.Fresh -> summary + "\nUpdated ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(sync.updatedAt))}" + if (sync.skipped > 0) " · ${sync.skipped} unavailable" else ""
            is LandmarkSyncState.Failed -> if (landmarks.isNotEmpty()) "$summary · saved data" else summary
            LandmarkSyncState.Idle -> if (landmarks.isNotEmpty()) "$summary · saved data" else summary
        }
        landmarkAdapter.submitList(items.toList()) { landmarkAdapter.notifyItemRangeChanged(0,landmarkAdapter.itemCount) }
    }
    private fun visitInProgress(id: Long) = visits.any { it.landmarkId == id && it.state in listOf("queued","submitting","pending") }
    private fun beginVisit(item: Landmark) {
        if (visits.any { it.landmarkId == item.id && it.state == "uncertain" }) {
            MaterialAlertDialogBuilder(this).setTitle("Previous visit unconfirmed")
                .setMessage("An earlier visit could not be confirmed. Recording again may count as a second visit. Continue only if you intend to record a new visit.")
                .setNegativeButton("Cancel",null).setPositiveButton("Record new visit") { _,_ -> acquireVisit(item) }.show()
        } else acquireVisit(item)
    }
    private fun acquireVisit(item: Landmark) {
        if (!repo.hasIdentity) { message("Unable to record this visit. Please contact support."); return }
        if (visits.any { it.landmarkId == item.id && it.state in listOf("queued","submitting","pending") }) { message("A visit to this landmark is already in progress."); return }
        currentLocation(requireGps = true) { loc ->
            userLocation = GeoPoint(loc.latitude,loc.longitude); renderMarkers()
            lifecycleScope.launch { try { repo.queueVisit(item,loc.latitude,loc.longitude); message("Visit queued. Follow its progress in Activity."); nav.selectedItemId = R.id.nav_activity } catch(e: CancellationException) { throw e } catch(e: Exception) { message(friendlyError(e)) } }
        }
    }

    private fun showDetails(item: Landmark) {
        val body = column().apply { setPadding(dp(20),dp(20),dp(20),dp(24)) }
        body.addView(label(item.title,22,dark,true))
        val image = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; contentDescription = if (item.image.isNullOrBlank()) "No photo available" else item.title }; body.addView(image,LinearLayout.LayoutParams(-1,dp(160))); loadImage(item,image)
        if (item.image.isNullOrBlank()) body.addView(label("No photograph provided",13,muted))
        val scoreLabel = label("Score: ${formatServerScore(item.score)}    •    ${item.visitCount} visits",16,green,true); body.addView(scoreLabel)
        body.addView(label("${number(item.lat,5)}, ${number(item.lon,5)}",14,muted))
        val averageLabel = label("Average distance: ${distance(item.avgDistance)}",14,muted); body.addView(averageLabel)
        body.addView(label("Landmark ID: ${item.id}",12,muted))
        val sheet = BottomSheetDialog(this)
        body.addView(button(if (visitInProgress(item.id)) "Visit in progress" else "Visit landmark") { sheet.dismiss(); beginVisit(item) }.apply { isEnabled = !visitInProgress(item.id) })
        body.addView(TextView(this).apply {
            text = "Delete landmark"; textSize = 15f; setTextColor(low); gravity = android.view.Gravity.CENTER
            minHeight = dp(48); isClickable = true; isFocusable = true
            background = RippleDrawable(ColorStateList.valueOf(0x1AB53B37), null, rounded(Color.WHITE,8))
            setOnClickListener { sheet.dismiss(); confirmDelete(item) }
        })
        body.addView(button("Close") { sheet.dismiss() })
        sheet.setContentView(scroll(body)); sheet.show()
        val detailsJob = lifecycleScope.launch {
            repo.db.landmarks().observe().collect { records ->
                val latest = records.firstOrNull { it.id == item.id }
                if (latest == null) { sheet.dismiss() }
                else {
                    scoreLabel.text = "Score: ${formatServerScore(latest.score)}    •    ${latest.visitCount} visits"
                    averageLabel.text = "Average distance: ${distance(latest.avgDistance)}"
                }
            }
        }
        sheet.setOnDismissListener { detailsJob.cancel() }
    }

    private fun makeActivity(): View { historyRows = column().apply { setPadding(dp(16),dp(12),dp(16),dp(16)) }; return scroll(historyRows) }
    private fun renderHistory() {
        historyRows.removeAllViews(); historyRows.addView(label("Visit history",24,dark,true))
        historyRows.addView(label("${visits.count { it.state == "done" }} completed · ${visits.count { it.state in listOf("queued","submitting","pending") }} in progress",14,muted))
        if (visits.isEmpty()) historyRows.addView(label("Your recorded visits will appear here.",15,muted))
        visits.forEach { visit ->
            val card = card(); card.addView(label(visit.landmarkTitle,18,dark,true)); card.addView(label(DateFormat.getDateTimeInstance().format(Date(visit.visitedAt)),13,muted))
            val description = when(visit.state) { "queued" -> "Queued · waiting to sync"; "submitting" -> "Submitting visit"; "pending" -> visit.message ?: "Processing visit"; "done" -> "Completed · ${distance(visit.distance)}" + when { visit.needsRefresh -> "\nUpdating landmark score…"; visit.message != null -> "\n${visit.message}"; else -> "" }; "uncertain" -> "Unconfirmed · ${visit.message ?: "Do not retry automatically."}"; else -> visit.message ?: "Visit failed" }
            card.addView(label(description,15,when(visit.state) { "failed" -> low; "uncertain", "queued", "pending", "submitting" -> mid; else -> green },true)); historyRows.addView(card)
        }
    }
    private fun makeAdd(): View {
        val root = column()
        val tabs = LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; setPadding(dp(16),dp(8),dp(16),dp(4)) }
        addSectionButton = button("Add landmark") { showingManage = false; renderAddSection(); maybeRequestAddGps() }
        manageSectionButton = button("Manage") {
            showingManage = true
            // Leave any typed draft/photo intact; do not acquire GPS just for management.
            if (locationJob?.isActive == true) locationJob?.cancel()
            renderAddSection()
        }
        tabs.addView(addSectionButton,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(8) })
        tabs.addView(manageSectionButton,LinearLayout.LayoutParams(0,-2,1f))
        root.addView(tabs)
        addForm = column().apply { setPadding(dp(16),dp(8),dp(16),dp(24)) }
        addForm.addView(label("Add a landmark",24,dark,true))
        addForm.addView(label("Record a place with its location. A photograph is optional.",14,muted))
        titleInput = field("Landmark title"); latInput = field("Latitude", coordinateType()); lonInput = field("Longitude", coordinateType())
        addForm.addView(outlined(titleInput,"Landmark title")); addForm.addView(outlined(latInput,"Latitude")); addForm.addView(outlined(lonInput,"Longitude"))
        gpsButton = button("Use current GPS location") { currentLocation { loc -> latInput.setText(loc.latitude.toString()); lonInput.setText(loc.longitude.toString()) } }
        addForm.addView(gpsButton)
        addForm.addView(label("Landmark photograph (optional)",18,dark,true))
        imagePreview = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; background = rounded(Color.rgb(228,237,232),12); contentDescription = "Selected landmark image" }
        addForm.addView(imagePreview,LinearLayout.LayoutParams(-1,dp(180)))
        imageInfo = label("Take or choose a photo, or save without one.",13,muted); addForm.addView(imageInfo)
        val photoButtons = LinearLayout(this)
        cameraButton = button("Take photo") { cancelLocationForPhoto(); capturePhoto() }
        chooseButton = button("Choose photo") {
            cancelLocationForPhoto()
            try { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            catch (_: android.content.ActivityNotFoundException) { message("Unable to open the photo chooser on this device.") }
        }
        photoButtons.addView(cameraButton,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(8) })
        photoButtons.addView(chooseButton,LinearLayout.LayoutParams(0,-2,1f)); addForm.addView(photoButtons)
        removeButton = button("Remove photo") { clearPhoto() }; addForm.addView(removeButton)
        addForm.addView(label("JPEG, PNG or WebP · upload up to 2 MB",13,muted))
        formProgress = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate=true; visibility=View.GONE }; addForm.addView(formProgress,LinearLayout.LayoutParams(-1,dp(4)))
        saveButton = button("Save landmark") { saveLandmark() }; addForm.addView(saveButton)
        addPage = scroll(addForm)
        managePage = column().apply { setPadding(dp(16),dp(8),dp(16),dp(12)) }
        managePage.addView(label("Manage landmarks",24,dark,true))
        val managementTabs = LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
        activeSectionButton = button("Active") { showingDeleted = false; renderManagement() }
        deletedSectionButton = button("Recently deleted") { showingDeleted = true; renderManagement() }
        managementTabs.addView(activeSectionButton,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(8) })
        managementTabs.addView(deletedSectionButton,LinearLayout.LayoutParams(0,-2,1.25f))
        managePage.addView(managementTabs)
        manageSummary = label("",14,muted); managePage.addView(manageSummary)
        manageAdapter = ManageAdapter()
        val manageList = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = manageAdapter
            clipToPadding = false
        }
        enablePointerScroll(manageList) { pixels ->
            if (manageList.canScrollVertically(if (pixels > 0) 1 else -1)) { manageList.scrollBy(0,pixels); true } else false
        }
        managePage.addView(manageList,LinearLayout.LayoutParams(-1,0,1f))
        val pages = FrameLayout(this)
        pages.addView(addPage,FrameLayout.LayoutParams(-1,-1))
        pages.addView(managePage,FrameLayout.LayoutParams(-1,-1))
        root.addView(pages,LinearLayout.LayoutParams(-1,0,1f))
        renderAddSection(); return root
    }
    private fun cancelLocationForPhoto() { if (locationJob?.isActive == true) locationJob?.cancel() }
    private fun capturePhoto() {
        if (operations.busy || photoBusy) return
        try {
            val file = PhotoFiles.newCapture(this); captureName = file.name
            camera.launch(FileProvider.getUriForFile(this,"$packageName.photos",file))
        } catch (_: Exception) { captureName?.let { PhotoFiles.captureFile(this,it)?.delete() }; captureName=null; message("Camera unavailable. Choose an existing photo instead.") }
    }
    private fun importPhoto(uri: Uri?, capture: File?) {
        if (photoBusy || operations.busy) { capture?.delete(); return }
        photoBusy = true; updateFormEnabled(); imageInfo.text = "Checking photo…"
        lifecycleScope.launch {
            var imported: PreparedPhoto? = null
            try {
                val prepared = withContext(Dispatchers.IO) { PhotoFiles.prepare(applicationContext,uri,capture).also { imported = it } }
                val previous = photo; photo = prepared.file; photoMime = prepared.mime; imported = null; previous?.delete()
                message("Photo ready to upload.")
            } catch (e: CancellationException) { throw e }
            catch (e: PhotoProblem) { message(e.message ?: "Choose a valid photograph.") }
            catch (_: Exception) { message("Unable to read this photo. Choose another.") }
            finally { imported?.file?.delete(); capture?.delete(); photoBusy = false; if (!isDestroyed && !isFinishing) updatePhotoUi() }
        }
    }
    private fun clearPhoto() { photo?.delete(); photo=null; photoMime=null; updatePhotoUi() }
    private fun updatePhotoUi() {
        if (!::imagePreview.isInitialized) return
        Glide.with(this).load(photo).fitCenter().into(imagePreview)
        imageInfo.text = photo?.let { "Photo selected · ${number(it.length()/1024.0,0)} KB" } ?: "Take or choose a photo, or save without one."
        chooseButton.text = if (photo == null) "Choose photo" else "Change photo"; updateFormEnabled()
    }
    private fun updateFormEnabled() {
        if (!::saveButton.isInitialized) return
        val enabled = !operations.busy && !photoBusy
        titleInput.isEnabled = enabled; chooseButton.isEnabled = enabled; cameraButton.isEnabled = enabled
        formProgress.visibility = if (operations.busy || photoBusy) View.VISIBLE else View.GONE
        latInput.isEnabled = enabled && locationAction == null; lonInput.isEnabled = enabled && locationAction == null
        saveButton.isEnabled = enabled && locationAction == null; saveButton.text = if (operations.busy) "Please wait…" else "Save landmark"
        gpsButton.isEnabled = enabled && locationAction == null; removeButton.visibility = if (photo == null) View.GONE else View.VISIBLE; removeButton.isEnabled=enabled
        renderManagement()
    }
    private fun confirmDelete(item: Landmark) {
        MaterialAlertDialogBuilder(this).setTitle("Delete landmark?")
            .setMessage("${item.title} will be hidden from the map and list. You can restore it later.")
            .setNegativeButton("Cancel",null).setPositiveButton("Delete") { _,_ ->
                val repository = repo; mutate("Landmark deleted") { repository.delete(item) }
            }.show()
    }
    private fun sectionStyle(control: MaterialButton, selected: Boolean) {
        control.isSelected = selected
        control.backgroundTintList = ColorStateList.valueOf(if (selected) green else Color.rgb(218,237,229))
        control.setTextColor(if (selected) Color.WHITE else dark)
    }
    private fun renderAddSection() {
        addPage.visibility = if (showingManage) View.GONE else View.VISIBLE
        managePage.visibility = if (showingManage) View.VISIBLE else View.GONE
        sectionStyle(addSectionButton,!showingManage); sectionStyle(manageSectionButton,showingManage)
        renderManagement()
    }
    private sealed class ManageItem {
        abstract val id: Long
        abstract val enabled: Boolean
        data class Active(val item: Landmark, override val enabled: Boolean) : ManageItem() { override val id get() = item.id }
        data class Deleted(val item: DeletedLandmark, override val enabled: Boolean) : ManageItem() { override val id get() = item.id }
    }
    private inner class ManageHolder(val row: LinearLayout) : RecyclerView.ViewHolder(row) {
        var image: ImageView? = null
    }
    private inner class ManageAdapter : ListAdapter<ManageItem, ManageHolder>(object : DiffUtil.ItemCallback<ManageItem>() {
        override fun areItemsTheSame(oldItem: ManageItem,newItem: ManageItem) = oldItem.id == newItem.id && oldItem::class == newItem::class
        override fun areContentsTheSame(oldItem: ManageItem,newItem: ManageItem) = oldItem == newItem
    }) {
        override fun onCreateViewHolder(parent: android.view.ViewGroup,viewType: Int) = ManageHolder(card().apply {
            layoutParams = RecyclerView.LayoutParams(-1,-2).apply { bottomMargin=dp(8) }
        })
        override fun onBindViewHolder(holder: ManageHolder,position: Int) {
            val entry = getItem(position)
            val row = holder.row
            holder.image?.let { Glide.with(applicationContext).clear(it) }
            holder.image = null
            row.removeAllViews()
            when(entry) {
                is ManageItem.Active -> {
                    val item = entry.item
                    val horizontal = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                    }
                    val thumbnail = ImageView(this@MainActivity).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        background = rounded(Color.rgb(228,237,232),10)
                        clipToOutline = true
                        // The adjacent title already identifies the landmark for accessibility.
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                    holder.image = thumbnail
                    horizontal.addView(thumbnail,LinearLayout.LayoutParams(dp(64),dp(64)).apply { marginEnd=dp(12) })
                    loadImage(item,thumbnail)
                    val info = column()
                    info.addView(label(item.title,16,dark,true).apply {
                        maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(0,0,0,dp(3))
                    })
                    info.addView(label("Score: ${formatServerScore(item.score)}",12,muted).apply {
                        maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(0,0,0,dp(2))
                    })
                    info.addView(label("${item.visitCount} visits",12,muted).apply { setPadding(0,0,0,0) })
                    horizontal.addView(info,LinearLayout.LayoutParams(0,-2,1f))
                    val delete = ImageButton(this@MainActivity).apply {
                        setImageResource(R.drawable.ic_manage_delete)
                        imageTintList = ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf()),intArrayOf(muted,low))
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        setPadding(dp(12),dp(12),dp(12),dp(12))
                        background = RippleDrawable(ColorStateList.valueOf(0x22B53B37),rounded(Color.rgb(255,241,240),12),null)
                        contentDescription = "Delete ${item.title}"
                        tooltipText = "Delete landmark"
                        isFocusable = true
                        isEnabled = entry.enabled
                        setOnClickListener { confirmDelete(item) }
                    }
                    horizontal.addView(delete,LinearLayout.LayoutParams(dp(48),dp(48)).apply { marginStart=dp(8) })
                    row.addView(horizontal)
                }
                is ManageItem.Deleted -> {
                    row.addView(label(entry.item.title,17,dark,true))
                    row.addView(button("Restore") {
                        val repository = repo; mutate("Landmark restored") { repository.restore(entry.item) }
                    }.apply { isEnabled = entry.enabled; contentDescription = "Restore ${entry.item.title}" })
                }
            }
        }
        override fun onViewRecycled(holder: ManageHolder) {
            holder.image?.let { Glide.with(applicationContext).clear(it) }
            holder.image = null
            holder.row.removeAllViews()
            super.onViewRecycled(holder)
        }
    }
    private fun renderManagement() {
        if (!::manageAdapter.isInitialized) return
        val activeIds = landmarks.map { it.id }.toHashSet()
        // A refresh may reconcile an externally restored item. Never show it in both sections.
        val recoverable = deleted.filter { it.id !in activeIds }
        activeSectionButton.text = "Active (${landmarks.size})"
        deletedSectionButton.text = "Recently deleted (${recoverable.size})"
        sectionStyle(activeSectionButton,!showingDeleted); sectionStyle(deletedSectionButton,showingDeleted)
        val enabled = !operations.busy && !photoBusy
        val rows: List<ManageItem> = if (showingDeleted) recoverable.map { ManageItem.Deleted(it,enabled) } else landmarks.map { ManageItem.Active(it,enabled) }
        manageSummary.text = when {
            operations.busy -> "Updating landmark…"
            showingDeleted && rows.isEmpty() -> "No deleted landmarks on this device."
            showingDeleted -> "Restore a previously deleted landmark."
            rows.isEmpty() -> "No active landmarks available."
            else -> "Select Delete to hide a landmark from the map and list."
        }
        manageAdapter.submitList(rows)
    }
    private fun saveLandmark() {
        if (operations.busy || photoBusy || locationAction != null) return
        val title = titleInput.text.toString().trim(); val lat = latInput.text.toString().toDoubleOrNull(); val lon = lonInput.text.toString().toDoubleOrNull(); val file = photo; val mime = photoMime
        if (title.isBlank()) { titleInput.error = "Enter a landmark title"; return }
        if (lat == null || lon == null || !validCoordinates(lat,lon)) { message("Enter valid latitude and longitude."); return }
        if (file != null && (mime == null || !file.isFile)) { message("Selected photo is unavailable. Choose another or remove it."); return }
        if (!repo.canUseApi) { message("Unable to save the landmark. Your details are retained. Refresh and try again."); return }
        val repository = repo
        mutate("Landmark added",clearForm=true) {
            val bytes = file?.let { withContext(Dispatchers.IO) { PhotoFiles.readBounded(it.inputStream(), LandmarkApi.IMAGE_LIMIT) } }
            repository.create(title,lat,lon,bytes,if (bytes == null) null else mime)
        }
    }
    private fun mutate(success: String, clearForm: Boolean = false, action: suspend () -> Unit) {
        if (operations.busy) { message("Another change is in progress."); return }
        if (!repo.canUseApi) { message("Unable to save changes. Refresh and try again."); return }
        // Only visits are queued offline. Never pretend a create/delete/restore was accepted.
        if (getSystemService(android.net.ConnectivityManager::class.java)?.activeNetwork == null) {
            message("You are offline. Reconnect to save changes."); return
        }
        operations.start(success,clearForm,action); updateFormEnabled()
    }

    private fun hasFineLocation() = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun hasLocation() = hasFineLocation() || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun setLocationBusy(busy: Boolean) {
        if (::gpsButton.isInitialized) {
            gpsButton.isEnabled = !busy
            gpsButton.text = if (busy) "Obtaining location…" else "Use current GPS location"
        }
    }
    private fun finishLocationRequest() {
        locationAction = null
        setLocationBusy(false); updateFormEnabled()
    }
    private fun currentLocation(requireGps: Boolean = false, action: (Location) -> Unit) {
        if (operations.busy) { message("Please wait until the current change finishes."); return }
        if (locationAction != null) { message("Already obtaining location."); return }
        locationAction = action
        locationRequiresGps = requireGps
        setLocationBusy(true); updateFormEnabled()
        if (hasLocation() && (!requireGps || hasFineLocation())) fetchLocation()
        else permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    // AndroidX Core 1.13+ provides a platform CancellationSignal overload,
    // compatible with the project's minimum API 26.
    @Suppress("MissingPermission")
    private suspend fun currentFix(lm: LocationManager, provider: String, timeoutMs: Long): Location? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Location?> { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                try {
                    LocationManagerCompat.getCurrentLocation(lm, provider, signal, ContextCompat.getMainExecutor(this@MainActivity)) { loc ->
                        if (continuation.isActive) continuation.resume(loc?.takeIf {
                            val age = android.os.SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos
                            validCoordinates(it.latitude, it.longitude) && age in 0L..30_000_000_000L
                        })
                    }
                } catch (_: SecurityException) {
                    if (continuation.isActive) continuation.resume(null)
                } catch (_: IllegalArgumentException) {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
    private fun fetchLocation() {
        if (locationJob?.isActive == true) return
        val callback = locationAction ?: return
        val requireGps = locationRequiresGps
        locationJob = lifecycleScope.launch {
            try {
                val lm = getSystemService(LOCATION_SERVICE) as LocationManager
                if (!LocationManagerCompat.isLocationEnabled(lm)) {
                    message("Turn on device location services and try again.")
                    return@launch
                }
                if (requireGps && !hasFineLocation()) {
                    message("Precise location permission is required for this action.")
                    return@launch
                }
                val gpsEnabled = hasFineLocation() && runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
                val networkEnabled = runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
                if (gpsEnabled) {
                    message("Obtaining current GPS location…")
                    val fix = currentFix(lm, LocationManager.GPS_PROVIDER, 25_000L)
                    if (fix != null) {
                        callback(fix)
                        if (!requireGps) message("GPS coordinates updated.")
                        return@launch
                    }
                }
                // A visit must use a GPS fix. An add form may explicitly accept
                // a real network-derived estimate instead of manual input.
                if (!requireGps && networkEnabled) {
                    val fix = currentFix(lm, LocationManager.NETWORK_PROVIDER, 12_000L)
                    if (fix != null) {
                        if (currentTab == R.id.nav_add) {
                            MaterialAlertDialogBuilder(this@MainActivity)
                                .setTitle("GPS fix unavailable")
                                .setMessage("Android obtained a network location estimate instead. Use it for this landmark, or enter coordinates manually?")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Use estimate") { _, _ -> callback(fix); message("Network location estimate applied.") }
                                .show()
                        }
                        return@launch
                    }
                }
                message(if (requireGps) "No GPS fix available. Enable precise location and retry."
                    else "No current location available. Retry or enter coordinates manually.")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message("Location unavailable. Check device settings and permissions, then retry.")
            } finally {
                finishLocationRequest()
            }
        }
    }
    override fun onResume() { super.onResume(); if (::map.isInitialized) { map.onResume(); if (!hasFineLocation() && userLocation != null) { userLocation=null; renderMarkers() } } }
    override fun onPause() { if (::map.isInitialized) map.onPause(); super.onPause() }
    override fun onStop() {
        locationJob?.cancel()
        // A location from an earlier session must not masquerade as current.
        if (::map.isInitialized && userLocation != null) { userLocation = null; renderMarkers() }
        super.onStop()
    }
    override fun onDestroy() { locationJob?.cancel(); locationAction = null; if (::map.isInitialized) map.onDetach(); super.onDestroy() }
    private fun loadImage(item: Landmark, view: ImageView) {
        // Images are fetched only by the same-origin, redirect-disabled API client.
        val source: Any? = repo.imageFile(item)
        Glide.with(this).load(source).placeholder(R.drawable.ic_pin).error(R.drawable.ic_pin).centerCrop().into(view)
    }
    private fun coordinateType() = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
    private fun field(hintText: String, type: Int = android.text.InputType.TYPE_CLASS_TEXT) = com.google.android.material.textfield.TextInputEditText(this).apply { hint=hintText; inputType=type; setSingleLine(true); setPadding(dp(10),dp(10),dp(10),dp(10)); minHeight=dp(48) }
    private fun outlined(input: EditText, caption: String) = TextInputLayout(this).apply {
        boxBackgroundMode=TextInputLayout.BOX_BACKGROUND_OUTLINE; hint=caption; input.hint=null; addView(input,LinearLayout.LayoutParams(-1,-2)); layoutParams=LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(8) }
    }
    private fun column() = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun scroll(child: View) = ScrollView(this).apply {
        isFillViewport=true; addView(child,FrameLayout.LayoutParams(-1,-2))
        enablePointerScroll(this) { pixels ->
            if (canScrollVertically(if (pixels > 0) 1 else -1)) { scrollBy(0,pixels); true } else false
        }
    }
    private fun pointerScroll(event: MotionEvent): Float =
        if (event.actionMasked == MotionEvent.ACTION_SCROLL &&
            (event.source and InputDevice.SOURCE_CLASS_POINTER) != 0)
            event.getAxisValue(MotionEvent.AXIS_VSCROLL).takeIf { it.isFinite() } ?: 0f else 0f
    private fun enablePointerScroll(view: View, move: (Int) -> Boolean) {
        view.setOnGenericMotionListener { _, event ->
            val delta = pointerScroll(event)
            if (delta == 0f) false else {
                val pixels = (-delta.coerceIn(-10f,10f) * dp(64)).toInt()
                if (pixels == 0) false else move(pixels)
            }
        }
    }
    private fun changeMapZoom(delta: Double) {
        map.controller.setZoom((map.zoomLevelDouble + delta).coerceIn(4.0,19.0))
    }
    private fun mapControl(icon: Int, description: String, action: () -> Unit) = ImageButton(this).apply {
        setImageResource(icon); imageTintList = ColorStateList.valueOf(green)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(12),dp(12),dp(12),dp(12))
        contentDescription = description; tooltipText = description; isFocusable = true
        background = RippleDrawable(ColorStateList.valueOf(0x33176B60),rounded(Color.WHITE,12),null)
        elevation = dp(3).toFloat()
        layoutParams = LinearLayout.LayoutParams(dp(48),dp(48)).apply { bottomMargin = dp(6) }
        setOnClickListener { action() }
    }
    private fun label(text: String, size: Int, color: Int, bold: Boolean=false) = TextView(this).apply { this.text=text; textSize=size.toFloat(); setTextColor(color); if(bold) setTypeface(null,Typeface.BOLD); setPadding(0,dp(4),0,dp(4)) }
    private fun button(text: String, action: () -> Unit) = MaterialButton(this).apply {
        this.text=text; isAllCaps=false; minHeight=dp(48)
        val states = arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf())
        backgroundTintList=ColorStateList(states,intArrayOf(Color.rgb(217,226,221),green))
        setTextColor(ColorStateList(states,intArrayOf(muted,Color.WHITE)))
        setOnClickListener { action() }
    }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius=dp(radius).toFloat() }
    private fun card() = column().apply { background=rounded(Color.WHITE,14); setPadding(dp(14),dp(12),dp(14),dp(12)); layoutParams=LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(10) } }
    private fun dp(value: Int) = (value*resources.displayMetrics.density+0.5f).toInt()
    private fun number(value: Double, digits: Int=2) = String.format(Locale.US,"%.${digits}f",value)
    private fun distance(value: Double?) = value?.let { if(it>=1000) "${number(it/1000)} km" else "${number(it)} m" } ?: "Not available"
    private fun message(text: String) { Snackbar.make(content,text,Snackbar.LENGTH_LONG).show() }
}
