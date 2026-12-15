package com.openleaf.reader.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import uniffi.openleaf_core.BookFormat

@Composable
fun BookCover(
    title: String,
    authors: List<String>,
    format: BookFormat,
    coverUrl: String?,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    if (!coverUrl.isNullOrBlank()) {
        SubcomposeAsyncImage(
            model = coverUrl,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(shape),
            loading = { FallbackCover(title, authors, format, modifier = Modifier.fillMaxSize()) },
            error = { FallbackCover(title, authors, format, modifier = Modifier.fillMaxSize()) },
        )
    } else {
        FallbackCover(title, authors, format, modifier = modifier.clip(shape))
    }
}

@Composable
private fun FallbackCover(
    title: String,
    authors: List<String>,
    format: BookFormat,
    modifier: Modifier = Modifier,
) {
    val paletteIndex = (title.hashCode().let { if (it < 0) -it else it }) % 4
    val gradients = listOf(
        listOf(Color(0xFF1B4332), Color(0xFF2D6A4F)),
        listOf(Color(0xFF5C2C16), Color(0xFF8C4A19)),
        listOf(Color(0xFF1E3A5F), Color(0xFF2E5B88)),
        listOf(Color(0xFF4A2545), Color(0xFF73396B)),
    )
    Box(
        modifier = modifier.background(Brush.verticalGradient(gradients[paletteIndex])),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Surface(
                color = Color.White.copy(alpha = 0.2f),
                shape = RoundedCornerShape(4.dp),
            ) {
                Text(
                    text = format.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Column {
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                if (authors.isNotEmpty()) {
                    Text(
                        text = authors.first(),
                        color = Color.White.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}
