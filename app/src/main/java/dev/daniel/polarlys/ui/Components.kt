package dev.daniel.polarlys.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.daniel.polarlys.R
import java.time.Instant

/** [IconButton] showing the drawable [icon], described for accessibility by the string [description]. */
@Composable
internal fun ResourceIconButton(
    @DrawableRes icon: Int,
    @StringRes description: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(painterResource(icon), contentDescription = stringResource(description))
    }
}

@Composable
internal fun TitledCard(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

/** Something the user should do, with the button to do it. */
@Composable
internal fun CallToAction(text: String, action: String, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            TextButton(
                onClick = onAction,
                modifier = Modifier.align(Alignment.End),
                // The default, primary, is barely readable on this card in some of Android's dynamic palettes.
                colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current),
            ) { Text(action) }
        }
    }
}

/** The background to what is above it, folded away until asked for. */
@Composable
internal fun Explanation(@StringRes text: Int, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        TextButton(onClick = { expanded = !expanded }) {
            Text(stringResource(if (expanded) R.string.explanation_hide else R.string.explanation_show))
        }
        AnimatedVisibility(expanded) {
            Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Shows [content] for loaded data, with a note if it is from earlier; otherwise why there is none. */
@Composable
internal fun <T> Loadable(load: Load<T>, content: @Composable (T) -> Unit) {
    when (load) {
        Load.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())

        is Load.Failed -> Text(load.reason.resolve(), color = MaterialTheme.colorScheme.error)

        is Load.Ready -> {
            content(load.data.value)
            val fetchedAt = dayAndTime(load.data.fetchedAt)
            val note = when {
                load.staleReason != null -> stringResource(R.string.data_stale, load.staleReason.resolve(), fetchedAt)
                load.data.offline -> stringResource(R.string.data_offline, fetchedAt)
                else -> null
            }
            if (note != null) {
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** Who measured or computed the data and as of when, with a link to the original file or page. */
@Composable
internal fun SourceLine(provider: String, url: String, modifier: Modifier = Modifier, asOf: Instant? = null) {
    val uriHandler = LocalUriHandler.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (asOf == null) provider else stringResource(R.string.source_as_of, provider, dayAndTime(asOf)),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        IconButton(onClick = { uriHandler.openUri(url) }) {
            Icon(
                painterResource(R.drawable.ic_open_in_new),
                contentDescription = stringResource(R.string.action_open_source, provider),
                Modifier.size(18.dp),
            )
        }
    }
}
