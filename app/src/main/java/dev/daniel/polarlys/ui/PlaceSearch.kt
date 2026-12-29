package dev.daniel.polarlys.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.R
import dev.daniel.polarlys.data.FoundPlace
import dev.daniel.polarlys.data.PlaceIndex
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Finds a town or village by name, on the phone itself. */
@Composable
internal fun PlaceSearch(
    onSelect: (Place) -> Unit,
    modifier: Modifier = Modifier,
    searchDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val focus = LocalFocusManager.current
    // Read with the first search, dropped when the user leaves the settings.
    val index = remember { lazy { loadPlaces(context) } }
    var query by rememberSaveable { mutableStateOf("") }
    // Null as long as there is nothing to search for.
    val found by produceState<List<FoundPlace>?>(null, query, locale) {
        value = if (query.substringBefore(',').isBlank() || query.trim().length < 2) {
            null
        } else {
            withContext(searchDispatcher) { index.value.search(query, locale) }
        }
    }
    Column(modifier) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.settings_search)) },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            singleLine = true,
        )
        found?.forEach { place ->
            FoundPlaceRow(
                place,
                locale,
                onClick = {
                    query = ""
                    focus.clearFocus()
                    onSelect(Place(place.name, place.point))
                },
            )
        }
        if (found?.isEmpty() == true) {
            Text(
                stringResource(R.string.settings_search_nothing),
                Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun FoundPlaceRow(place: FoundPlace, locale: Locale, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(place.name, style = MaterialTheme.typography.bodyLarge)
        // The coordinates tell villages of the same name in the same region apart.
        val area = listOf(place.region, place.country(locale)).filter { it.isNotEmpty() }.distinct().joinToString()
        Text(
            "$area (${place.point.latitude}, ${place.point.longitude})",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private fun loadPlaces(context: Context) =
    PlaceIndex(context.resources.openRawResource(R.raw.places).use { it.readBytes() })
