package dev.daniel.polarlys.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import dev.daniel.polarlys.R
import dev.daniel.polarlys.data.HttpStatusException
import dev.daniel.polarlys.data.UnexpectedResponseException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** A string resource plus its format arguments, which may be [UiText]s themselves. */
@Immutable
data class UiText(@field:StringRes val id: Int, val args: List<Any>) {
    constructor(@StringRes id: Int, vararg args: Any) : this(id, args.toList())

    @Suppress("SpreadOperator") // A handful of arguments at most.
    @Composable
    @ReadOnlyComposable
    fun resolve(): String = stringResource(id, *args.map { if (it is UiText) it.resolve() else it }.toTypedArray())

    /** For text outside the UI: notifications. */
    @Suppress("SpreadOperator") // A handful of arguments at most.
    fun resolve(context: Context): String =
        context.getString(id, *args.map { if (it is UiText) it.resolve(context) else it }.toTypedArray())
}

/** What went wrong, in the user's terms rather than the exception's English developer message. */
fun Throwable.toUiText(): UiText = when (this) {
    is HttpStatusException -> UiText(R.string.error_http, code)
    is UnknownHostException, is ConnectException -> UiText(R.string.error_offline)
    is SocketTimeoutException -> UiText(R.string.error_timeout)
    is UnexpectedResponseException -> UiText(R.string.error_unexpected_response)
    else -> UiText(R.string.error_other)
}
