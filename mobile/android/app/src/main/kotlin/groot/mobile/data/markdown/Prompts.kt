package groot.mobile.data.markdown

import android.content.Context
import groot.mobile.R
import org.json.JSONArray
import java.time.LocalDate

/** The built-in writing prompts, identical to spec/prompts.json and the web app's copy (W8). */
class Prompts(private val list: List<String>) {
    /** Same prompt on every device for a given day: `prompts[dayOfYear mod count]`. */
    fun ofDay(date: LocalDate): Int = date.dayOfYear % list.size

    operator fun get(i: Int): String = list[((i % list.size) + list.size) % list.size]

    val size: Int get() = list.size

    companion object {
        fun load(context: Context): Prompts {
            val json = context.resources.openRawResource(R.raw.prompts).bufferedReader().use { it.readText() }
            return Prompts(parse(json))
        }

        fun parse(json: String): List<String> = JSONArray(json).let { a -> (0 until a.length()).map { a.getString(it) } }

        /** A draft whose first line is the prompt as a quote (DESIGN.md §8.4). */
        fun draftText(prompt: String): String = "> $prompt\n\n"
    }
}
