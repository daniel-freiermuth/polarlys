package dev.daniel.polarlys.ui

import android.annotation.SuppressLint
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.R
import dev.daniel.polarlys.sky.GeoPoint
import kotlinx.coroutines.launch

/** Where the user watches the sky: searched by name, taken from the phone's location once, or typed in. */
@Composable
internal fun PlaceSettings(place: Place?, onSave: (Place) -> Unit, modifier: Modifier = Modifier) {
    var name by rememberSaveable(place) { mutableStateOf(place?.name.orEmpty()) }
    var latitude by rememberSaveable(place) { mutableStateOf(place?.point?.latitude?.toString().orEmpty()) }
    var longitude by rememberSaveable(place) { mutableStateOf(place?.point?.longitude?.toString().orEmpty()) }
    val defaultName = stringResource(R.string.place_default_name)
    val lat = parseDegrees(latitude, GeoPoint.POLE)
    val lon = parseDegrees(longitude, GeoPoint.HALF_CIRCLE)

    TitledCard(stringResource(R.string.settings_place), modifier) {
        Text(stringResource(R.string.settings_place_description), style = MaterialTheme.typography.bodyMedium)
        PlaceSearch(onSelect = onSave)
        LocationButton(onLocate = { onSave(Place(name.trim().ifEmpty { defaultName }, it)) })
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.settings_place_name)) },
            placeholder = { Text(defaultName) },
            singleLine = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DegreesField(R.string.settings_latitude, latitude, lat != null, { latitude = it }, Modifier.weight(1f))
            DegreesField(R.string.settings_longitude, longitude, lon != null, { longitude = it }, Modifier.weight(1f))
        }
        val entered = if (lat != null && lon != null) {
            Place(name.trim().ifEmpty { defaultName }, GeoPoint(lat, lon))
        } else {
            null
        }
        Button(onClick = { entered?.let(onSave) }, enabled = entered != null && entered != place) {
            Text(stringResource(R.string.action_save))
        }
    }
}

@Composable
private fun DegreesField(
    label: Int,
    value: String,
    valid: Boolean,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = { Text(stringResource(label)) },
        isError = value.isNotEmpty() && !valid,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
        singleLine = true,
    )
}

/** Degrees between -[limit] and [limit], with a decimal point or comma; null for anything else. */
internal fun parseDegrees(text: String, limit: Double): Double? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in -limit..limit }

private enum class Locating { Idle, Busy, Denied, Failed }

@SuppressLint("MissingPermission") // locate() only runs once the permission is granted.
@Composable
private fun LocationButton(onLocate: (GeoPoint) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(Locating.Idle) }

    fun locate() {
        state = Locating.Busy
        scope.launch {
            val location = currentLocation(context)
            state = if (location == null) Locating.Failed else Locating.Idle
            location?.let(onLocate)
        }
    }

    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) locate() else state = Locating.Denied
    }
    Column(modifier) {
        OutlinedButton(
            onClick = {
                val permission = ContextCompat.checkSelfPermission(context, locationPermission)
                if (permission == PackageManager.PERMISSION_GRANTED) locate() else request.launch(locationPermission)
            },
            enabled = state != Locating.Busy,
        ) {
            Icon(painterResource(R.drawable.ic_my_location), contentDescription = null)
            Text(stringResource(R.string.settings_use_location), Modifier.padding(start = 8.dp))
        }
        when (state) {
            Locating.Idle -> Unit
            Locating.Busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
            Locating.Denied -> ErrorText(R.string.location_denied)
            Locating.Failed -> ErrorText(R.string.location_failed)
        }
    }
}

@Composable
private fun ErrorText(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}
