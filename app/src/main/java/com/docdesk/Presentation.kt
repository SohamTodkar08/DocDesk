package com.docdesk

import java.net.URI
import java.util.zip.ZipFile
import org.w3c.dom.Element

data class Presentation(val width: Long, val height: Long, val slides: List<SlidePreview>) {
    val aspectRatio: Float get() = (width.toFloat() / height).coerceIn(.2f, 5f)
}

data class SlidePreview(val background: Int?, val elements: List<SlideElement>)
data class SlideBounds(val x: Long, val y: Long, val width: Long, val height: Long)
data class SlideElement(
    val bounds: SlideBounds,
    val paragraphs: List<SlideParagraph> = emptyList(),
    val image: String? = null,
    val fill: Int? = null,
    val outline: Int? = null,
    val ellipse: Boolean = false,
    val textInset: Long = 91440
)
data class SlideParagraph(val runs: List<SlideRun>, val alignment: String, val bullet: String?)
data class SlideRun(val field: Field, val points: Float, val color: Int?)

internal object PresentationReader {
    fun read(zip: ZipFile, paths: List<String>, sections: List<Section>): Presentation {
        val dimensions = root(zip, "ppt/presentation.xml")?.children("sldSz", P)?.firstOrNull()
        val width = dimensions?.getAttribute("cx")?.toLongOrNull()?.takeIf { it in 1..100_000_000 } ?: 12192000
        val height = dimensions?.getAttribute("cy")?.toLongOrNull()?.takeIf { it in 1..100_000_000 } ?: 6858000
        val slides = paths.zip(sections).map { (path, section) ->
            val slide = requireNotNull(root(zip, path))
            val links = links(zip, path)
            val layoutPath = links.firstOrNull { it.type == "slideLayout" }?.path
            val layout = layoutPath?.let { root(zip, it) }
            val master = layoutPath?.let { links(zip, it).firstOrNull { link -> link.type == "slideMaster" } }
                ?.path?.let { root(zip, it) }
            val fields = slide.elements("t", A).zip(section.fields).toMap()
            val tree = slide.children("cSld", P).firstOrNull()?.children("spTree", P)?.firstOrNull()
            val elements = tree?.let { node ->
                (0 until node.childNodes.length).mapNotNull { node.childNodes.item(it) as? Element }
                    .filter { it.namespaceURI == P && it.localName in listOf("sp", "pic") }
                    .mapNotNull { shape(it, fields, links, layout, master) }
            }.orEmpty()
            val background = listOfNotNull(slide, layout, master).firstNotNullOfOrNull { layer ->
                layer.children("cSld", P).firstOrNull()?.children("bg", P)?.firstOrNull()
                    ?.children("bgPr", P)?.firstOrNull()?.solidColor()
            }
            SlidePreview(background, elements)
        }
        return Presentation(width, height, slides)
    }

    private data class Link(val id: String, val type: String, val path: String)

    private fun links(zip: ZipFile, path: String): List<Link> {
        val directory = path.substringBeforeLast('/')
        val rels = root(zip, "$directory/_rels/${path.substringAfterLast('/')}.rels") ?: return emptyList()
        return rels.elements("Relationship", "*").mapNotNull { element ->
            if (element.getAttribute("TargetMode") == "External") return@mapNotNull null
            val target = runCatching { URI("/$path").resolve(element.getAttribute("Target")).normalize() }.getOrNull()
                ?: return@mapNotNull null
            val local = target.path?.removePrefix("/") ?: return@mapNotNull null
            if (target.scheme != null || target.authority != null || !local.startsWith("ppt/")) return@mapNotNull null
            Link(element.getAttribute("Id"), element.getAttribute("Type").substringAfterLast('/'), local)
        }
    }

    private fun root(zip: ZipFile, path: String): Element? = zip.getEntry(path)?.let { entry ->
        zip.getInputStream(entry).use { parseXml(it.readBounded()).documentElement }
    }

    private fun shape(
        element: Element, fields: Map<Element, Field>, links: List<Link>, layout: Element?, master: Element?
    ): SlideElement? {
        val placeholder = element.elements("ph", P).firstOrNull()
        val inherited = listOfNotNull(layout, master).mapNotNull { layer ->
            if (placeholder == null) null else layer.elements("sp", P).firstOrNull { shape ->
                val candidate = shape.elements("ph", P).firstOrNull() ?: return@firstOrNull false
                val index = placeholder.getAttribute("idx")
                if (index.isNotEmpty() && candidate.getAttribute("idx") == index) true
                else if (index.isEmpty() || layer == master) {
                    val type = placeholder.getAttribute("type").ifBlank { "body" }
                    candidate.getAttribute("type").ifBlank { "body" } == type ||
                        type == "ctrTitle" && candidate.getAttribute("type") == "title"
                } else false
            }
        }
        val properties = element.children("spPr", P).firstOrNull()
        val bounds = (listOf(element) + inherited).firstNotNullOfOrNull { it.bounds() } ?: return null
        val body = element.children("txBody", P).firstOrNull()
        val title = placeholder?.getAttribute("type") in listOf("title", "ctrTitle")
        val paragraphs = body?.children("p", A)?.map { paragraph ->
            val paragraphStyle = paragraph.children("pPr", A).firstOrNull()
            val default = paragraphStyle?.children("defRPr", A)?.firstOrNull()
            val runs = paragraph.elements("t", A).mapNotNull { text ->
                val field = fields[text] ?: return@mapNotNull null
                val style = (text.parentNode as? Element)?.children("rPr", A)?.firstOrNull()
                val size = style?.getAttribute("sz")?.toFloatOrNull() ?: default?.getAttribute("sz")?.toFloatOrNull()
                SlideRun(field, size?.div(100)?.coerceIn(1f, 400f) ?: if (title) 32f else 20f,
                    style?.solidColor() ?: default?.solidColor())
            }
            SlideParagraph(runs, paragraphStyle?.getAttribute("algn").orEmpty(),
                paragraphStyle?.children("buChar", A)?.firstOrNull()?.getAttribute("char"))
        }.orEmpty()
        val embed = element.elements("blip", A).firstOrNull()?.getAttributeNS(R, "embed")
        val image = links.firstOrNull { it.type == "image" && it.id == embed }?.path
        val outline = properties?.children("ln", A)?.firstOrNull()?.solidColor()
        return SlideElement(bounds, paragraphs, image, properties?.solidColor(), outline,
            properties?.children("prstGeom", A)?.firstOrNull()?.getAttribute("prst") == "ellipse",
            body?.children("bodyPr", A)?.firstOrNull()?.getAttribute("lIns")?.toLongOrNull()
                ?.coerceIn(0, 2_000_000) ?: 91440)
    }

    private fun Element.bounds(): SlideBounds? {
        val transform = children("spPr", P).firstOrNull()?.children("xfrm", A)?.firstOrNull() ?: return null
        val offset = transform.children("off", A).firstOrNull() ?: return null
        val size = transform.children("ext", A).firstOrNull() ?: return null
        return SlideBounds(
            offset.getAttribute("x").toLongOrNull() ?: return null,
            offset.getAttribute("y").toLongOrNull() ?: return null,
            size.getAttribute("cx").toLongOrNull()?.takeIf { it > 0 } ?: return null,
            size.getAttribute("cy").toLongOrNull()?.takeIf { it > 0 } ?: return null
        )
    }

    private fun Element.solidColor(): Int? {
        val solid = children("solidFill", A).firstOrNull() ?: return null
        val hex = solid.children("srgbClr", A).firstOrNull()?.getAttribute("val")
        return hex?.takeIf { it.length == 6 }?.toIntOrNull(16)?.or(0xff000000.toInt())
    }
}
