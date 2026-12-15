package com.inkslate.desktop

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalTestApi::class)
class PagesMenuTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `pages opens at the page in view`() {
        val source = DesktopSources.open(BlankDocumentFactory.create(temp.root, BlankDocumentFactory.Spec(name = "Long", pageCount = 60)).getOrThrow())!!
        try {
            for (page in listOf(0, 30, 59)) runDesktopComposeUiTest(width = 900, height = 800) {
                val asked = java.util.Collections.synchronizedList(ArrayList<Int>())
                setContent { InkSlateTheme {
                    PagesSheet(source = source, currentPage = page, layout = com.inkslate.core.PageLayout.VERTICAL, onLayoutChange = {},
                        thumbnailFor = { asked += it; null }, onApply = {}, onGoToPage = {}, onExport = {}, onDismiss = {})
                } }
                waitForIdle()
                val texts = onNodeWithTag("pages-grid").onChildren().fetchSemanticsNodes().flatMap { n ->
                    fun all(x: androidx.compose.ui.semantics.SemanticsNode): List<String> =
                        x.config.getOrElseNullable(SemanticsProperties.Text) { null }.orEmpty().map { it.text } + x.children.flatMap(::all)
                    all(n)
                }
                val numbers = texts.mapNotNull { Regex("\\d+").find(it)?.value?.toInt() }
                assertTrue("page ${page + 1} is showing: $texts", page + 1 in numbers)
                if (page == 30) assertFalse("not from the beginning", 1 in numbers)
                assertEquals("its thumbnail first", page, asked.first())
            }
        } finally { source.close() }
    }
}
