package io.app.enclose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.app.enclose.EncloseApp
import io.app.enclose.R
import io.app.enclose.data.CityCoverage
import io.app.enclose.data.CityOutline
import io.app.enclose.data.Coverage
import io.app.enclose.data.CoverageBasis
import io.app.enclose.data.SnapDisplay
import io.app.enclose.data.Territory
import io.app.enclose.geo.GeoClip
import io.app.enclose.geo.GeoPolygon
import io.app.enclose.geo.LatLng
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
import org.maplibre.android.geometry.LatLng as MlLatLng

/**
 * One city on the map with the ground still unclaimed picked out, opened from
 * a city in the profile's coverage breakdown — the answer to "what am I
 * missing?" that a percentage alone can't give.
 *
 * The city's outline comes from [io.app.enclose.data.CityBoundaries], fetched
 * when the profile measured it, so this normally reads the cache. Without an
 * outline (offline on first look, or none in OpenStreetMap) the claims are
 * still shown, with a note saying why nothing is highlighted.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CityMapScreen(
    city: String,
    onBack: () -> Unit,
    /** Every name this city's claims are filed under; see [CityCoverage.names]. */
    names: List<String> = listOf(city),
    encloseViewModel: EncloseViewModel = viewModel(),
) {
    val res = LocalResources.current
    val app = LocalContext.current.applicationContext as EncloseApp
    val territories by encloseViewModel.territories.collectAsStateWithLifecycle()
    val basemap by encloseViewModel.basemapStyle.collectAsStateWithLifecycle()
    val outlinesOn by encloseViewModel.cityOutlines.collectAsStateWithLifecycle()
    // Bumped by Refresh: fetch this city's outline afresh, past the cache.
    var refreshes by remember { mutableIntStateOf(0) }

    val filed = remember(territories, names) { territories.filter { it.city.trim() in names } }
    // The lookup is keyed on the claims filed under this city, compared by value:
    // they are what it asks with, and a walk claimed in another city must not
    // send another request.
    val lookup by produceState<OutlineLookup?>(initialValue = null, city, filed, refreshes) {
        val country = Coverage.countryOf(filed)
        val refresh = refreshes > 0
        // What's on the phone first, at once: the claims, and the stored
        // outline if there is one. A lookup — up to two network timeouts —
        // only ever updates the screen, never holds it blank. A refresh starts
        // from the loading card instead, since it's the new answer that's wanted.
        val stored = if (refresh) null else app.cityBoundaries.cached(city, country)
        value = if (refresh) {
            null
        } else {
            OutlineLookup(stored, lookingUp = outlinesOn && filed.isNotEmpty() && stored == null)
        }
        // No claims (all deleted, or a screen restored after they were):
        // nothing to tell same-named places apart by, so no lookup at all
        // rather than one that takes the first Springfield it finds.
        if (filed.isEmpty()) return@produceState
        val outline = app.cityBoundaries.boundary(
            city = city,
            country = country,
            claimPoints = Coverage.samplePoints(filed),
            force = refresh,
        )
        value = OutlineLookup(outline, lookingUp = false)
    }
    // Measured against every claim, not only the filed ones: a loop filed under
    // the next town can cover ground in this one (see Coverage.claimsIn).
    val data by produceState<CityMapData?>(initialValue = null, city, filed, territories, lookup) {
        val found = lookup
        value = if (found == null) {
            null
        } else {
            withContext(Dispatchers.Default) {
                CityMapData.of(city, filed, territories, found.outline?.polygons, found.lookingUp)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(city, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.city_map_back),
                        )
                    }
                },
                actions = {
                    // Only where it can do something: with outlines off nothing
                    // is fetched, so a refresh would quietly do nothing.
                    if (outlinesOn) {
                        IconButton(onClick = { refreshes++ }, enabled = data != null) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = stringResource(R.string.city_map_refresh),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val missingColor = MaterialTheme.colorScheme.error
            val outlineColor = MaterialTheme.colorScheme.primary
            CoverageMap(
                data = data,
                dark = basemap.isDark(isSystemInDarkTheme()),
                missingColor = missingColor,
                outlineColor = outlineColor,
                modifier = Modifier.fillMaxSize(),
            )

            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(12.dp),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val current = data
                    val coverage = current?.coverage
                    when {
                        current == null || current.lookingUp -> {
                            Text(stringResource(R.string.city_map_loading), style = MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        coverage != null && coverage.basis == CoverageBasis.CITY_OUTLINE -> {
                            Text(
                                stringResource(R.string.city_map_claimed, res.formatPercent(coverage.percent)),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                stringResource(R.string.city_map_remaining, res.formatArea(coverage.remainingSqMeters)),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                // The claims' own colours, oldest first and each once,
                                // since that is how the map draws them.
                                val claimColors = current.claims
                                    .sortedBy { it.claimedAtEpochMs }
                                    .map { it.colorHex.uppercase() }
                                    .distinct()
                                    .map(::hexColor)
                                LegendChip(
                                    claimColors.ifEmpty { listOf(outlineColor) },
                                    stringResource(R.string.city_map_legend_claimed),
                                )
                                LegendChip(listOf(missingColor), stringResource(R.string.city_map_legend_missing))
                            }
                        }
                        else -> Text(
                            stringResource(
                                if (outlinesOn) R.string.city_map_no_outline else R.string.city_map_outlines_off,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

/** What is known of the city's outline so far; [lookingUp] while an answer is still on its way. */
private data class OutlineLookup(val outline: CityOutline?, val lookingUp: Boolean)

@Composable
private fun LegendChip(colors: List<Color>, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // One swatch per colour, capped so a rainbow of claims can't push the
        // label off the card.
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            colors.take(MAX_LEGEND_SWATCHES).forEach { color ->
                Box(
                    Modifier
                        .size(12.dp)
                        .background(color.copy(alpha = 0.6f), RoundedCornerShape(3.dp)),
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

private const val MAX_LEGEND_SWATCHES = 6

private const val SRC_MISSING = "city-src-missing"
private const val SRC_OUTLINE = "city-src-outline"
private const val SRC_CLAIMS = "city-src-claims"

/**
 * A plain MapLibre view for this one screen. [EncloseMap] carries the walk,
 * the location puck and the camera memory, none of which belong here; this
 * draws three sources and frames the city.
 */
@Composable
private fun CoverageMap(
    data: CityMapData?,
    dark: Boolean,
    missingColor: Color,
    outlineColor: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val mapView = remember { MapView(context).apply { onCreate(null) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var framed by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        // Adding the observer replays ON_START/ON_RESUME on an already-started
        // activity, which is what starts the map here.
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            map = null
            style = null
            mapView.onDestroy()
        }
    }

    LaunchedEffect(Unit) { mapView.getMapAsync { map = it } }

    // A basemap or theme change builds a new style; sources go with the old one.
    LaunchedEffect(map, dark, missingColor, outlineColor) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(Style.Builder().fromUri(basemapStyleUrl(dark))) { loaded ->
            loaded.addSource(GeoJsonSource(SRC_MISSING))
            loaded.addSource(GeoJsonSource(SRC_CLAIMS))
            loaded.addSource(GeoJsonSource(SRC_OUTLINE))
            loaded.addLayer(
                FillLayer("city-lyr-missing", SRC_MISSING).withProperties(
                    PropertyFactory.fillColor(missingColor.toArgb()),
                    PropertyFactory.fillOpacity(0.28f),
                ),
            )
            loaded.addLayer(
                FillLayer("city-lyr-claims-fill", SRC_CLAIMS).withProperties(
                    PropertyFactory.fillColor(Expression.get("color")),
                    PropertyFactory.fillOpacity(0.45f),
                ),
            )
            loaded.addLayer(
                LineLayer("city-lyr-claims-line", SRC_CLAIMS).withProperties(
                    PropertyFactory.lineColor(Expression.get("color")),
                    PropertyFactory.lineWidth(1.5f),
                ),
            )
            loaded.addLayer(
                LineLayer("city-lyr-outline", SRC_OUTLINE).withProperties(
                    PropertyFactory.lineColor(outlineColor.toArgb()),
                    PropertyFactory.lineWidth(2.5f),
                    PropertyFactory.lineDasharray(arrayOf(2f, 1.5f)),
                ),
            )
            style = loaded
        }
    }

    LaunchedEffect(style, data) {
        val s = style ?: return@LaunchedEffect
        val d = data ?: return@LaunchedEffect
        val outline = d.coverage?.outline.orEmpty()
        s.getSourceAs<GeoJsonSource>(SRC_MISSING)?.setGeoJson(polygonsFeature(d.missing))
        s.getSourceAs<GeoJsonSource>(SRC_OUTLINE)?.setGeoJson(polygonsFeature(outline))
        s.getSourceAs<GeoJsonSource>(SRC_CLAIMS)?.setGeoJson(
            FeatureCollection.fromFeatures(
                // Oldest first, so newer claims draw on top, as on the main map.
                d.claims.sortedBy { it.claimedAtEpochMs }.mapNotNull { t ->
                    val polygons = SnapDisplay.polygonsFor(t)
                    if (polygons.isEmpty()) return@mapNotNull null
                    Feature.fromGeometry(MultiPolygon.fromLngLats(lngLats(polygons))).apply {
                        addStringProperty("color", t.colorHex)
                    }
                },
            ),
        )
        if (!framed) {
            val points = outline.flatten().flatten().ifEmpty { d.claims.flatMap { it.ring } }
            if (points.size >= 2) {
                val bounds = LatLngBounds.Builder()
                    .includes(points.map { MlLatLng(it.lat, it.lng) })
                    .build()
                val pad = with(density) { 48.dp.roundToPx() }
                // Extra at the top so the summary card doesn't cover the city.
                map?.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, pad, pad * 3, pad, pad))
                framed = true
            } else if (points.size == 1) {
                map?.moveCamera(CameraUpdateFactory.newLatLngZoom(MlLatLng(points[0].lat, points[0].lng), 14.0))
                framed = true
            }
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun polygonsFeature(polygons: List<GeoPolygon>): FeatureCollection =
    if (polygons.isEmpty()) {
        FeatureCollection.fromFeatures(emptyList())
    } else {
        FeatureCollection.fromFeature(Feature.fromGeometry(MultiPolygon.fromLngLats(lngLats(polygons))))
    }

/** MultiPolygon coordinates, each ring explicitly closed as GeoJSON wants. */
private fun lngLats(polygons: List<GeoPolygon>): List<List<List<Point>>> =
    polygons.map { poly ->
        poly.filter { it.size >= 3 }.map { ring ->
            val points = ring.map { p: LatLng -> Point.fromLngLat(p.lng, p.lat) }
            if (points.first() != points.last()) points + points.first() else points
        }
    }.filter { it.isNotEmpty() }
