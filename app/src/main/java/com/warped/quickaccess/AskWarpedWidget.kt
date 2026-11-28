package com.warped.quickaccess

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.components.CircleIconButton
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.material3.ColorProviders
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.warped.R
import com.warped.ui.theme.WarpedDarkColorScheme
import com.warped.ui.theme.WarpedLightColorScheme
import com.warped.util.QuickAccessAction
import com.warped.util.QuickAccessIntents

/**
 * "Ask Warped" home-screen widget: a primary pill that opens a NEW chat with
 * the keyboard up, and a round button that reopens the last conversation.
 * Deliberately static (no model/chat data), so it never needs updates.
 * Colours: Material You dynamic colours on Android 12+, the app's brand
 * Material 3 scheme below that.
 */
class AskWarpedWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val newChat = QuickAccessIntents.intent(context, QuickAccessAction.NEW_CHAT)
        val lastChat = QuickAccessIntents.intent(context, QuickAccessAction.OPEN_LAST_CHAT)
        val askLabel = context.getString(R.string.widget_ask_warped)
        val lastLabel = context.getString(R.string.widget_last_chat)
        provideContent {
            val colors = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                GlanceTheme.colors
            } else {
                BrandColors
            }
            GlanceTheme(colors = colors) {
                WidgetContent(
                    askLabel = askLabel,
                    lastLabel = lastLabel,
                    onNewChat = actionStartActivity(newChat),
                    onLastChat = actionStartActivity(lastChat),
                )
            }
        }
    }

    private companion object {
        val BrandColors = ColorProviders(
            light = WarpedLightColorScheme,
            dark = WarpedDarkColorScheme,
        )
    }
}

@Composable
private fun WidgetContent(
    askLabel: String,
    lastLabel: String,
    onNewChat: Action,
    onLastChat: Action,
) {
    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(28.dp)
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = GlanceModifier
                .defaultWeight()
                .fillMaxHeight()
                .cornerRadius(22.dp)
                .background(GlanceTheme.colors.primaryContainer)
                .clickable(onNewChat)
                .semantics { contentDescription = askLabel }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                provider = ImageProvider(R.drawable.logo),
                contentDescription = null,
                modifier = GlanceModifier.size(28.dp).cornerRadius(14.dp),
            )
            Spacer(GlanceModifier.width(10.dp))
            Text(
                text = askLabel,
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onPrimaryContainer,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                ),
            )
        }
        Spacer(GlanceModifier.width(6.dp))
        CircleIconButton(
            imageProvider = ImageProvider(R.drawable.history_24),
            contentDescription = lastLabel,
            onClick = onLastChat,
            backgroundColor = GlanceTheme.colors.secondaryContainer,
            contentColor = GlanceTheme.colors.onSecondaryContainer,
        )
    }
}

/** Manifest entry point for [AskWarpedWidget]. */
class AskWarpedWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AskWarpedWidget()
}
