package app.simplifymy.browser.feature.browser

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Favicon
import app.simplifymy.browser.ui.component.ListRow
import app.simplifymy.browser.ui.component.MenuRow
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Space

private val SUGGESTION_ICON = 24.dp

sealed interface Suggestion {
    data class Page(val title: String, val url: String) : Suggestion
    data class Search(val text: String) : Suggestion
}

data class Completion(val input: String, val text: String)

@Composable
fun SuggestionList(
    suggestions: List<Suggestion>,
    nearBottom: Boolean,
    onPick: (Suggestion) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = if (nearBottom) Alignment.BottomCenter else Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxWidth()
                .padding(horizontal = Space.base, vertical = Space.gutter)
                .liquidGlass(shape = RoundedCornerShape(24.dp), elevated = true, surfaceAlpha = 0.985f, useBackdropBlur = false),
            reverseLayout = nearBottom,
        ) {
            items(suggestions) { suggestion ->
                when (suggestion) {
                    is Suggestion.Page -> ListRow(
                        title = suggestion.title.ifEmpty { suggestion.url },
                        subtitle = suggestion.url,
                        onClick = { onPick(suggestion) },
                        leading = { Favicon(suggestion.url, size = SUGGESTION_ICON) },
                    )
                    is Suggestion.Search -> MenuRow(suggestion.text, { onPick(suggestion) }, icon = BrowserIcons.Search)
                }
            }
        }
    }
}

@Preview
@Composable
private fun SuggestionListPreview() {
    BrowserTheme {
        SuggestionList(
            suggestions = listOf(
                Suggestion.Page("Example Domain", "https://example.com/"),
                Suggestion.Search("example search"),
                Suggestion.Search("example domain names"),
            ),
            nearBottom = false,
            onPick = {},
        )
    }
}
