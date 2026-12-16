package com.betterintelligence.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.betterintelligence.R
import com.betterintelligence.cloud.CloudProviderId

private data class ProviderBrand(
    @DrawableRes val logo: Int,
    val darkTile: Color,
    val lightTile: Color = darkTile,
    val logoTint: Color? = null,
)

private fun CloudProviderId.brand(): ProviderBrand? = when (this) {
    CloudProviderId.OPENAI -> ProviderBrand(R.drawable.cloud_brand_openai, Color(0xFF292B2A))
    CloudProviderId.ANTHROPIC -> ProviderBrand(R.drawable.cloud_brand_claude, Color(0xFF3B241D), Color(0xFF542E22))
    CloudProviderId.GEMINI -> ProviderBrand(R.drawable.cloud_brand_gemini, Color(0xFF202646), Color(0xFF2A3056))
    CloudProviderId.XAI -> ProviderBrand(R.drawable.cloud_brand_grok, Color(0xFF252529), Color(0xFF161619))
    CloudProviderId.PERPLEXITY -> ProviderBrand(R.drawable.cloud_brand_perplexity, Color(0xFF133437), Color(0xFF12464A))
    CloudProviderId.MISTRAL -> ProviderBrand(R.drawable.cloud_brand_mistral, Color(0xFF382519), Color(0xFF43291B))
    CloudProviderId.DEEPSEEK -> ProviderBrand(R.drawable.cloud_brand_deepseek, Color(0xFF192951), Color(0xFFE4ECFF))
    CloudProviderId.GROQ -> ProviderBrand(R.drawable.cloud_brand_groq, Color(0xFF412319), Color(0xFF572B20), Color(0xFFF55036))
    CloudProviderId.OPENROUTER -> ProviderBrand(R.drawable.cloud_brand_openrouter, Color(0xFF322943), Color(0xFF4F3C6C))
    CloudProviderId.CUSTOM -> null
}

/** Decorative branding; the adjacent provider/model label carries the accessible name. */
@Composable
internal fun CloudProviderLogoTile(
    provider: CloudProviderId,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
) {
    val scheme = MaterialTheme.colorScheme
    val brand = provider.brand()
    val tileColor = if (brand == null) {
        scheme.secondaryContainer
    } else if (scheme.surface.luminance() < 0.5f) {
        brand.darkTile
    } else {
        brand.lightTile
    }
    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(size * 0.28f),
        color = tileColor,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (brand == null) {
                Icon(Icons.Default.Dns, null, Modifier.size(size * 0.56f), tint = scheme.onSecondaryContainer)
            } else {
                Image(
                    painter = painterResource(brand.logo),
                    contentDescription = null,
                    modifier = Modifier.size(size * 0.60f),
                    colorFilter = brand.logoTint?.let { ColorFilter.tint(it) },
                )
            }
        }
    }
}
