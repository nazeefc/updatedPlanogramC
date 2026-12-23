package com.impulse.tamimi.tamimimerchandising.planogram.data

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.impulse.tamimi.tamimimerchandising.compliance.Box
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

class OnlineComplianceEngine(
    context: Context,
    private val progress: (String) -> Unit = {}
) : ComplianceEngine {
    private val app = context.applicationContext

    override suspend fun compare(
        display: DisplayEntity, skus: List<DisplaySkuEntity>
    ): ComplianceResult = withContext(Dispatchers.IO) {
        val products = skus.distinctBy { it.articleNo }
        require(products.isNotEmpty() && products.none { it.articleNo.isBlank() }) { "Invalid SKU list." }
        val catalogue = JSONArray()
        products.forEach {
            catalogue.put(JSONObject().put("id", it.articleNo).put("name", it.skuName))
        }
        progress("Checking the planogram and employee photo…")
        val plan = load(display.planogramUrl, 2400) ?: error("Cannot load planogram. Check the image and internet connection.")
        val rawPhoto = CapturedPhotoStore.capturedBitmap ?: load(display.afterImageUrl, 2800) ?: error("Cannot load employee photo. Check the image and internet connection.")
        val photo = rawPhoto.enhanceForAi()
        require(minOf(plan.width, plan.height, photo.width, photo.height) >= 160) {
            "Image resolution too low. Provide a clearer planogram or employee photo."
        }
        val models = linkedSetOf<String>()
        var cached = 0
        var requests = 0
        suspend fun analyze(task: String, body: JSONObject, ids: Set<String>): JSONObject {
            val result = GeminiClient.post(task, body.put("catalogue", catalogue))
            val rows = result.getJSONArray("items").rows()
            require(rows.size == ids.size && rows.map { it.getString("id") }.toSet() == ids) {
                "Invalid product list from AI. Retry."
            }
            models += result.getString("model")
            requests++
            if (result.optBoolean("cached")) cached++
            return result
        }

        progress("Reading the approved shelf layout…")
        val layout = analyze("plan", JSONObject().put("image", plan.jpeg()), products.map { it.articleNo }.toSet())
            .getJSONArray("items").rows().associate { it.getString("id") to it.placement() }
        val groups = products.sortedWith(compareBy({ layout.getValue(it.articleNo).shelf },
            { layout.getValue(it.articleNo).position })).chunked(12)
        val image = photo.jpeg()
        val observations = mutableMapOf<String, JSONObject>()
        var extras = emptyList<JSONObject>()
        var missingReferences = 0
        for ((index, group) in groups.withIndex()) {
            if (index > 0) kotlinx.coroutines.delay(1500)
            progress("Verifying products · batch ${index + 1} of ${groups.size}")
            val targets = group.chunked(3).flatMap { chunk ->
                coroutineScope {
                    chunk.map { sku ->
                        async {
                            val placement = layout.getValue(sku.articleNo)
                            JSONObject().put("id", sku.articleNo).put("shelf", placement.shelf)
                                .put("position", placement.position).put("facings", placement.facings)
                                .put("reference", load(sku.skuImageUrl, 448)?.jpeg())
                        }
                    }.awaitAll()
                }
            }
            missingReferences += targets.count { !it.has("reference") }
            suspend fun inspect(batch: List<JSONObject>, includeExtras: Boolean): JSONObject {
                val payload = JSONObject().put("image", image).put("targets", JSONArray(batch))
                    .put("extras", includeExtras)
                return analyze("check", payload, batch.map { it.getString("id") }.toSet())
            }
            val result = inspect(targets, index == 0)
            if (index == 0) extras = result.getJSONArray("extras").rows()
            val retry = mutableListOf<JSONObject>()
            for (row in result.getJSONArray("items").rows()) {
                val id = row.getString("id")
                observations[id] = row
                val box = row.box(photo) ?: continue
                val target = targets.first { it.getString("id") == id }
                if (row.getString("identity") == "UNCLEAR" && target.has("reference")) {
                    val crop = Bitmap.createBitmap(photo, box.x, box.y, box.w, box.h)
                    retry += target.put("crop", crop.jpeg())
                    if (crop !== photo) crop.recycle()
                }
            }
            if (retry.isNotEmpty()) {
                progress("Checking ${retry.size} uncertain labels against product photos…")
                for (row in inspect(retry, false).getJSONArray("items").rows()) {
                    if (row.getString("identity") !in setOf("MISSING", "UNCLEAR"))
                        observations[row.getString("id")] = row
                }
            }
        }
        progress("Validating evidence and calculating compliance…")
        val crops = CropStore(app, "online-${display.displayId}")
        val boxes = observations.mapValues { it.value.box(photo) }
        val positions = products.mapIndexed { i, sku ->
            val id = sku.articleNo
            val row = observations.getValue(id)
            val expected = layout.getValue(id)
            val actual = row.placement()
            val box = boxes[id]
            val conflict = box != null && boxes.any { (other, b) -> other != id && b != null && box.samePack(b) }
            val visible = row.getString("visible")
            val finding = score(expected, actual, Identity.valueOf(row.getString("identity")),
                sku.skuName, visible, box != null, conflict)
            PositionResult(
                display.displayId, i + 1, finding.status, sku.skuName, sku.skuImageUrl,
                visible.ifBlank { null }, box?.let { crops.save(photo, it, i + 1) },
                "Plan: ${expected.label()}\nPhoto: ${actual.label()}",
                if (conflict) "The same photo region was assigned to multiple products. Check manually."
                else row.getString("reason"), id, finding
            )
        }.toMutableList()
        val used = boxes.values.filterNotNull().toMutableList()
        for (row in extras) {
            val box = row.box(photo) ?: continue
            if (used.any { it.samePack(box) }) continue
            used += box
            val number = positions.size + 1
            positions += PositionResult(display.displayId, number, PositionStatus.EXTRA,
                "Not planned", null, row.getString("visible"), crops.save(photo, box, number),
                row.placement().label(), row.getString("reason"), finding = Finding.EXTRA)
        }
        ComplianceResult(display.displayId, products.size, positions, buildString {
            append("AI: ${models.joinToString()} · $cached/$requests cached analyses.")
            if (missingReferences > 0) append(" $missingReferences reference images unavailable.")
            if (positions.any { it.status == PositionStatus.UNCLEAR })
                append(" Review unclear items. Use a clear, straight-on photo of the whole display.")
        })
    }

    private suspend fun load(url: String?, edge: Int): Bitmap? {
        if (url == null || !url.startsWith("https://")) return null
        val request = ImageRequest.Builder(app).data(url).allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED).size(edge).build()
        return (app.imageLoader.execute(request) as? SuccessResult)?.drawable?.toBitmap()
    }
}

private fun Bitmap.jpeg(): String {
    val bytes = ByteArrayOutputStream()
    check(compress(Bitmap.CompressFormat.JPEG, 90, bytes)) { "Cannot encode image." }
    return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
}

private fun Bitmap.enhanceForAi(): Bitmap {
    return try {
        val enhanced = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(enhanced)
        val paint = android.graphics.Paint()
        val colorMatrix = android.graphics.ColorMatrix().apply {
            set(floatArrayOf(
                1.2f, 0f, 0f, 0f, 10f,
                0f, 1.2f, 0f, 0f, 10f,
                0f, 0f, 1.2f, 0f, 10f,
                0f, 0f, 0f, 1f, 0f
            ))
        }
        paint.colorFilter = android.graphics.ColorMatrixColorFilter(colorMatrix)
        canvas.drawBitmap(this, 0f, 0f, paint)
        enhanced
    } catch (_: Exception) {
        this
    }
}

private fun JSONArray.rows() = List(length()) { getJSONObject(it) }
private fun JSONObject.placement() = Placement(getInt("shelf"), getInt("position"), getInt("facings"))

private fun JSONObject.box(photo: Bitmap): Box? {
    val coords = getJSONArray("box")
    if (coords.length() != 4) return null
    val (top, left, bottom, right) = List(4) { coords.getInt(it) }
    if (top !in 0 until bottom || bottom > 1000 || left !in 0 until right || right > 1000) return null
    val x = left * photo.width / 1000
    val y = top * photo.height / 1000
    return Box(x, y, right * photo.width / 1000 - x, bottom * photo.height / 1000 - y)
        .takeIf { it.w > 0 && it.h > 0 }
}

private fun Box.samePack(other: Box): Boolean {
    val w = (minOf(x + this.w, other.x + other.w) - maxOf(x, other.x)).coerceAtLeast(0)
    val h = (minOf(y + this.h, other.y + other.h) - maxOf(y, other.y)).coerceAtLeast(0)
    val intersection = w * h
    return intersection > 0.75 * (this.w * this.h + other.w * other.h - intersection)
}
