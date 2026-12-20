package groot.mobile.data

import groot.mobile.data.markdown.Edit
import groot.mobile.data.markdown.LineStyle
import groot.mobile.data.markdown.MarkdownEdit
import groot.mobile.data.markdown.Prompts
import groot.mobile.data.model.normalizeTag
import groot.mobile.data.model.splitTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class MarkdownEditTest {
    @Test
    fun `bold wraps the selection and unwraps it again`() {
        val on = MarkdownEdit.toggleInline(Edit("a word here", 2, 6), "**")
        assertEquals("a **word** here", on.text)
        val off = MarkdownEdit.toggleInline(on, "**")
        assertEquals("a word here", off.text)
    }

    @Test
    fun `checklist toggles on each selected line`() {
        val e = MarkdownEdit.toggleLine(Edit("milk\neggs", 0, 9), LineStyle.Checklist)
        assertEquals("- [ ] milk\n- [ ] eggs", e.text)
    }

    @Test
    fun `enter continues a list and ends it on an empty item`() {
        val cont = MarkdownEdit.continueList("- one", Edit("- one\n", 6, 6))
        assertEquals("- one\n- ", cont?.text)
        val end = MarkdownEdit.continueList("- one\n- ", Edit("- one\n- \n", 9, 9))
        // The list ends with one blank line before the cursor, so the next paragraph is not read as part of the item.
        assertEquals("- one\n\n", end?.text)
        assertEquals(7, end?.start)
        val mid = MarkdownEdit.continueList("- one\n- \nafter", Edit("- one\n- \n\nafter", 9, 9))
        assertEquals("- one\n\n\nafter", mid?.text)
        assertEquals(7, mid?.start)
        // No list line above the empty item: the marker and the newline both go.
        assertEquals(Edit("", 0, 0), MarkdownEdit.continueList("- ", Edit("- \n", 3, 3)))
        assertEquals(Edit("text\n", 5, 5), MarkdownEdit.continueList("text\n- ", Edit("text\n- \n", 8, 8)))
        assertEquals(Edit("text\n\n", 6, 6), MarkdownEdit.continueList("text\n\n- [ ] ", Edit("text\n\n- [ ] \n", 13, 13)))
        assertNull(MarkdownEdit.continueList("plain", Edit("plain\n", 6, 6)))
    }

    @Test
    fun `tags are normalised the same way as on the web`() {
        assertEquals("walks", normalizeTag("Walks,"))
        assertEquals("morning", normalizeTag("#Morning "))
        assertEquals("hill-station", normalizeTag("hill   station"))
        assertEquals("", normalizeTag(" #, "))
        assertEquals(listOf("walks", "sea", "coast"), splitTags("walks, #Sea  coast,walks"))
    }

    @Test
    fun `tapping a checkbox flips only that box`() {
        val text = "- [ ] a\n- [x] b"
        assertEquals("- [x] a\n- [x] b", MarkdownEdit.toggleCheckbox(text, 0))
        assertEquals("- [ ] a\n- [ ] b", MarkdownEdit.toggleCheckbox(text, 1))
    }

    @Test
    fun `bundled prompts match spec and the prompt of the day is shared`() {
        val spec = File("../../../spec/prompts.json").readText()
        val bundled = File("src/main/res/raw/prompts.json").readText()
        assertEquals(Prompts.parse(spec), Prompts.parse(bundled))
        val p = Prompts(Prompts.parse(spec))
        assertEquals(LocalDate.of(2026, 3, 1).dayOfYear % Prompts.parse(spec).size, p.ofDay(LocalDate.of(2026, 3, 1)))
    }
}
