package com.senzaproject.senzatools.platform.flashtool

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Parser scatter berformat XML (mis. Open_scatter.xml). Skema XML scatter tidak dibakukan dan
 * berbeda antar-versi tool, jadi parser ini TOLERAN: setiap elemen yang punya nama partisi
 * dianggap satu partisi, dan nilainya boleh berupa atribut ATAU elemen anak.
 *
 * Kunci yang dikenali (huruf besar-kecil, "_" dan "-" diabaikan):
 *  - nama:      partition_name | name
 *  - file:      file_name | filename | file | image | image_file
 *  - download:  is_download | download | flash   (true/1/yes)  atau  operation_type (UPDATE/BOOTLOADERS = ya)
 *  - alamat:    linear_start_addr | start_addr | start | address | offset
 *  - ukuran:    partition_size | size | length
 *  - region:    region | storage_type | type
 *  - info umum: platform | chip | soc, project, storage, config_version | version
 *
 * Kalau tak satu pun elemen terbaca sebagai partisi, hasilnya Error — bukan data tebakan.
 */
internal object ScatterXml {

    private fun norm(k: String) = k.lowercase().filter { it.isLetterOrDigit() }

    private fun fields(e: Element): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        val attrs = e.attributes
        for (i in 0 until attrs.length) {
            val a = attrs.item(i)
            m[norm(a.nodeName)] = a.nodeValue.orEmpty().trim()
        }
        var c: Node? = e.firstChild
        while (c != null) {
            if (c is Element && !hasElementChild(c)) {
                m.putIfAbsent(norm(c.tagName), c.textContent.orEmpty().trim())
            }
            c = c.nextSibling
        }
        return m
    }

    private fun hasElementChild(e: Element): Boolean {
        var c: Node? = e.firstChild
        while (c != null) { if (c is Element) return true; c = c.nextSibling }
        return false
    }

    private fun first(m: Map<String, String>, vararg keys: String): String? =
        keys.firstNotNullOfOrNull { k -> m[k]?.takeIf { it.isNotEmpty() } }

    private fun truthy(v: String?) = v != null && (v.equals("true", true) || v == "1" || v.equals("yes", true))

    fun parse(text: String): ScatterFile.Result {
        val doc = try {
            val f = DocumentBuilderFactory.newInstance()
            f.isNamespaceAware = false
            f.isExpandEntityReferences = false
            try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (_: Throwable) {}
            f.newDocumentBuilder().parse(ByteArrayInputStream(text.trimStart('\uFEFF').toByteArray(Charsets.UTF_8)))
        } catch (t: Throwable) {
            return ScatterFile.Result.Error("XML scatter tidak bisa dibaca: ${t.message ?: t.javaClass.simpleName}")
        }

        var platform = ""; var project = ""; var storage = ""; var version = ""
        val parts = ArrayList<ScatterFile.Partition>()

        fun visit(e: Element) {
            val m = fields(e)
            val name = first(m, "partitionname")
                ?: first(m, "name")?.takeIf {
                    m.containsKey("filename") || m.containsKey("file") || m.containsKey("linearstartaddr") ||
                        m.containsKey("partitionsize") || m.containsKey("startaddr") || m.containsKey("size")
                }
            if (name != null && !hasPartitionDescendant(e)) {
                val file = first(m, "filename", "file", "imagefile", "image").orEmpty()
                val op = m["operationtype"]?.uppercase()
                val dl = when {
                    first(m, "isdownload", "download", "flash") != null -> truthy(first(m, "isdownload", "download", "flash"))
                    op != null -> op == "UPDATE" || op == "BOOTLOADERS"
                    else -> file.isNotBlank()
                }
                parts.add(
                    ScatterFile.Partition(
                        index = first(m, "partitionindex", "index", "id").orEmpty(),
                        name = name,
                        fileName = file,
                        isDownload = dl,
                        linearStart = ScatterFile.parseNum(first(m, "linearstartaddr", "startaddr", "start", "address", "offset")),
                        size = ScatterFile.parseNum(first(m, "partitionsize", "size", "length")),
                        region = first(m, "region", "storagetype", "type").orEmpty()
                    )
                )
            } else {
                if (platform.isEmpty()) platform = first(m, "platform", "chip", "soc").orEmpty()
                if (project.isEmpty()) project = first(m, "project").orEmpty()
                if (storage.isEmpty()) storage = first(m, "storage").orEmpty()
                if (version.isEmpty()) version = first(m, "configversion", "version").orEmpty()
            }
            var c: Node? = e.firstChild
            while (c != null) { if (c is Element) visit(c); c = c.nextSibling }
        }

        visit(doc.documentElement)
        if (parts.isEmpty()) {
            return ScatterFile.Result.Error("Tidak ada partisi yang terbaca di XML ini. Kirim contoh isi file-nya supaya parser disesuaikan.")
        }
        return ScatterFile.Result.Ok(ScatterFile.Parsed(platform, project, storage, version, parts))
    }

    private fun isPartitionLike(e: Element): Boolean = fields(e).containsKey("partitionname")

    /** Elemen "pembungkus" yang di dalamnya masih ada elemen ber-partition_name bukan partisi itu sendiri. */
    private fun hasPartitionDescendant(e: Element): Boolean {
        var c: Node? = e.firstChild
        while (c != null) {
            if (c is Element && (isPartitionLike(c) || hasPartitionDescendant(c))) return true
            c = c.nextSibling
        }
        return false
    }
}
