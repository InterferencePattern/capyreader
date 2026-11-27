package com.capyreader.app.ui.articles.detail

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.capyreader.app.R
import com.capyreader.app.common.shareArticle
import com.capyreader.app.ui.articles.FullContentLoadingIcon
import com.capyreader.app.ui.components.ToolbarTooltip
import com.jocmp.capy.Article
import com.jocmp.capy.Article.FullContentState.LOADED
import com.jocmp.capy.Article.FullContentState.LOADING
import com.jocmp.capy.articles.speakableText
import com.jocmp.capy.articles.spokenMinutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.NumberFormat

private val slideSpec = spring<IntOffset>(stiffness = 700f)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ArticleBottomBar(
    show: Boolean,
    article: Article,
    hasNextArticle: Boolean,
    onToggleExtractContent: () -> Unit,
    onToggleRead: () -> Unit,
    onToggleStar: () -> Unit,
    onSelectNext: () -> Unit,
    onListen: () -> Unit,
    isListening: Boolean = false,
) {
    val context = LocalContext.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(1f),
        contentAlignment = Alignment.BottomCenter
    ) {
        AnimatedVisibility(
            visible = show,
            enter = slideInVertically(initialOffsetY = { it }, animationSpec = slideSpec) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }, animationSpec = slideSpec) + fadeOut(),
        ) {
            val view = LocalView.current

            HorizontalFloatingToolbar(
                expanded = true,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = ArticleBarDefaults.FloatingToolbarBottomGap),
            ) {
                ToolbarTooltip(
                    positioning = TooltipAnchorPosition.Above,
                    message = stringResource(R.string.article_view_mark_as_read)
                ) {
                    IconButton(onClick = { onToggleRead() }) {
                        Icon(
                            if (article.read) Icons.Outlined.FiberManualRecord else Icons.Rounded.FiberManualRecord,
                            contentDescription = stringResource(R.string.article_view_mark_as_read),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                ToolbarTooltip(
                    positioning = TooltipAnchorPosition.Above,
                    message = stringResource(R.string.article_view_star)
                ) {
                    IconButton(onClick = { onToggleStar() }) {
                        Icon(
                            if (article.starred) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                            contentDescription = stringResource(R.string.article_view_star),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                ToolbarTooltip(
                    positioning = TooltipAnchorPosition.Above,
                    message = stringResource(R.string.article_bottom_bar_next_article)
                ) {
                    IconButton(
                        enabled = hasNextArticle,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onSelectNext()
                        },
                    ) {
                        Icon(
                            Icons.Rounded.ExpandMore,
                            contentDescription = stringResource(R.string.article_bottom_bar_next_article),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                ToolbarTooltip(
                    positioning = TooltipAnchorPosition.Above,
                    message = stringResource(R.string.extract_full_content)
                ) {
                    IconButton(onClick = { onToggleExtractContent() }) {
                        if (article.fullContent == LOADING) {
                            FullContentLoadingIcon()
                        } else {
                            Icon(
                                painterResource(id = extractIcon(article.fullContent)),
                                contentDescription = stringResource(R.string.extract_full_content),
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
                // While this article is the one being spoken the button pauses it, as a podcast
                // card in the reader does; the mini player lives with the list.
                val listenLabel = if (isListening) {
                    stringResource(R.string.audio_player_pause)
                } else {
                    listenLabel(article.content)
                }

                ToolbarTooltip(
                    positioning = TooltipAnchorPosition.Above,
                    message = listenLabel
                ) {
                    IconButton(onClick = { onListen() }) {
                        Icon(
                            if (isListening) Icons.Rounded.Pause else Icons.Rounded.Headphones,
                            contentDescription = listenLabel,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                ToolbarTooltip(
                    positioning = TooltipAnchorPosition.Above,
                    message = stringResource(R.string.article_share)
                ) {
                    IconButton(onClick = { context.shareArticle(article = article) }) {
                        Icon(
                            Icons.Rounded.Share,
                            contentDescription = stringResource(R.string.article_share),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * "Listen", plus how much of it there is: the character count a Speech Provider bills for and
 * the duration a listener actually cares about. Both come from the article the reader is
 * currently showing, so turning on Full Content changes them, and neither costs a request.
 */
@Composable
private fun listenLabel(content: String): String {
    // Off the main thread: the parse is cheap but a long article would still stutter the
    // toolbar's slide-in. Until it lands the button reads plainly, and tapping it works either way.
    val characters by produceState(0, content) {
        value = withContext(Dispatchers.Default) { speakableText(content).length }
    }

    if (characters == 0) {
        return stringResource(R.string.article_bottom_bar_listen)
    }

    val minutes = spokenMinutes(characters)

    return pluralStringResource(
        R.plurals.article_bottom_bar_listen_estimate,
        minutes,
        minutes,
        NumberFormat.getIntegerInstance().format(characters),
    )
}

@Composable
private fun extractIcon(fullContentState: Article.FullContentState) = when (fullContentState) {
    LOADED -> R.drawable.icon_article_filled
    Article.FullContentState.ERROR -> R.drawable.icon_article_error
    else -> R.drawable.icon_article_empty
}
