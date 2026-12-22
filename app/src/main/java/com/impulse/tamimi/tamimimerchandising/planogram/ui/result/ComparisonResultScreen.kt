package com.impulse.tamimi.tamimimerchandising.planogram.ui.result

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.impulse.tamimi.tamimimerchandising.planogram.data.ComplianceResult
import com.impulse.tamimi.tamimimerchandising.planogram.data.PositionResult
import com.impulse.tamimi.tamimimerchandising.planogram.data.PositionStatus

/**
 * Screen 3: the compliance summary and one row per planned position, approved product
 * against what the photo shows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComparisonResultScreen(
    onBack: () -> Unit,
    viewModel: ComparisonResultViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Comparison Result", fontSize = 18.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        }
    ) { inner ->
        val result = state.result
        when {
            state.running -> Box(
                Modifier
                    .fillMaxSize()
                    .padding(inner),
                Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Comparing…",
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = state.progress,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 40.dp)
                    )
                }
            }

            state.error != null -> Box(
                Modifier
                    .fillMaxSize()
                    .padding(inner)
                    .padding(24.dp),
                Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(state.error!!, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = viewModel::compare) { Text("Retry") }
                }
            }

            result != null -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(inner)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                item {
                    Text(
                        text = buildString {
                            append(result.displayId)
                            state.display?.category?.let { append(" — ").append(it) }
                        },
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                item { SummaryCard(result) }

                item {
                    Text(
                        text = "Products (${result.positions.size})",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }

                items(result.positions, key = { it.position }) { position ->
                    PositionCard(
                        position = position,
                        employeePhotoUrl = state.display?.afterImageUrl
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(result: ComplianceResult) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = "Compliance Summary",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))

            result.productPercent?.let {
                Text("Product match " + "%.1f%%".format(it), fontWeight = FontWeight.SemiBold)
            }
            Text("Placement coverage " + "%.1f%%".format(result.coveragePercent) +
                " · ${result.matchCount + result.mismatchCount}/${result.expected} assessed")
            val percent = result.matchPercent
            Text(
                text = if (percent == null) {
                    "Compliance —"
                } else {
                    "Compliance ${"%.1f".format(percent)}%"
                },
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { (percent ?: 0f) / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Expected: ${result.expected} · Unclear and extras excluded from compliance",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Tally("Match", result.matchCount, MatchGreen)
                Tally("Mismatch", result.mismatchCount, MismatchRed)
                Tally("Unclear", result.unclearCount, UnclearAmber)
                Tally("Extra", result.extraCount, MaterialTheme.colorScheme.primary)
            }

            result.note?.let { note ->
                Spacer(Modifier.height(14.dp))
                Text(
                    text = note,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun Tally(label: String, count: Int, color: Color) {
    Column {
        Text(text = "$label: $count", fontSize = 13.sp, color = color)
    }
}

@Composable
private fun PositionCard(position: PositionResult, employeePhotoUrl: String?) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ProductThumb(
                    label = "SKU reference",
                    url = position.approvedImageUrl,
                    modifier = Modifier.weight(1f)
                )
                ProductThumb(
                    label = "Employee photo",
                    url = position.visibleImageUrl ?: employeePhotoUrl,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(12.dp))

            Field("Display ID", position.displayId)
            position.articleNo?.let { Field("Article no.", it) }
            Field("Location", position.location)
            Field(
                label = "App result",
                value = position.finding?.label ?: position.status.label,
                valueColor = position.status.color
            )
            Field("Approved product", position.approvedProduct)
            Field("Visible product", position.visibleProduct ?: "—")

            position.reason?.let { reason ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = reason,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(132.dp)
        )
        Text(text = value, fontSize = 13.sp, color = valueColor)
    }
}

@Composable
private fun ProductThumb(label: String, url: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.85f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            if (url != null) {
                AsyncImage(
                    model = url,
                    contentDescription = label,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = "No image",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private val MatchGreen = Color(0xFF4CAF50)
private val MismatchRed = Color(0xFFE57373)
private val UnclearAmber = Color(0xFFFFB74D)

private val PositionStatus.label: String
    get() = when (this) {
        PositionStatus.MATCH -> "Match"
        PositionStatus.MISMATCH -> "Mismatch"
        PositionStatus.UNCLEAR -> "Unclear"
        PositionStatus.EXTRA -> "Extra"
        PositionStatus.NOT_EVALUATED -> "Not evaluated"
    }

private val PositionStatus.color: Color
    @Composable get() = when (this) {
        PositionStatus.MATCH -> MatchGreen
        PositionStatus.MISMATCH -> MismatchRed
        PositionStatus.UNCLEAR -> UnclearAmber
        PositionStatus.EXTRA -> MaterialTheme.colorScheme.primary
        PositionStatus.NOT_EVALUATED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
