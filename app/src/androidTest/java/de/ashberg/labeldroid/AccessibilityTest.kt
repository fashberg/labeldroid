package de.ashberg.labeldroid

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckPreset
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckResult.AccessibilityCheckResultType
import com.google.android.apps.common.testing.accessibility.framework.Parameters
import com.google.android.apps.common.testing.accessibility.framework.uielement.AccessibilityHierarchyAndroid
import com.google.android.apps.common.testing.accessibility.framework.utils.contrast.BitmapImage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/** Prüft die Hauptseiten mit derselben Bibliothek wie der Pre-Launch-Bericht von Google Play: Beschriftungen, Kontrast, Größe der Tippflächen. */
@RunWith(AndroidJUnit4::class)
class AccessibilityTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private val findings = mutableListOf<String>()

    private fun root(): AccessibilityNodeInfo {
        repeat(50) { ins.uiAutomation.clearCache(); ins.uiAutomation.rootInActiveWindow?.takeIf { it.packageName == ctx.packageName }?.let { return it }; Thread.sleep(200) }
        throw AssertionError("App nicht im Vordergrund")
    }

    private fun nodes(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> =
        if (n == null) emptyList() else listOf(n) + (0 until n.childCount).flatMap { nodes(n.getChild(it)) }

    private fun tap(label: String) {
        repeat(30) {
            var n = nodes(root()).find { it.text?.toString() == label || it.contentDescription?.toString() == label }
            while (n != null && !n.isClickable) n = n.parent
            if (n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) { Thread.sleep(1200); return }
            // Auf kleinen Bildschirmen liegt es vielleicht weiter unten.
            if (it % 5 == 4) nodes(root()).find { n -> n.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            Thread.sleep(200)
        }
        throw AssertionError("„$label“ nicht gefunden")
    }

    private fun check(page: String) {
        val hierarchy = AccessibilityHierarchyAndroid.newBuilder(root(), ctx).build()
        val parameters = Parameters().apply { putScreenCapture(BitmapImage(ins.uiAutomation.takeScreenshot())) }
        for (c in AccessibilityCheckPreset.getAccessibilityHierarchyChecksForPreset(AccessibilityCheckPreset.LATEST))
            for (r in c.runCheckOnHierarchy(hierarchy, null, parameters)) {
                if (r.type != AccessibilityCheckResultType.ERROR && r.type != AccessibilityCheckResultType.WARNING) continue
                val e = r.element
                // Am unteren Rand abgeschnitten, die Beschriftung liegt außerhalb.
                if (e != null && e.boundsInScreen.bottom >= ctx.resources.displayMetrics.heightPixels) continue
                findings += "$page ${r.type} ${c.javaClass.simpleName}: ${r.getMessage(Locale.ENGLISH)} [${e?.text ?: e?.contentDescription ?: e?.className} ${e?.boundsInScreen}]"
            }
    }

    private fun s(id: Int) = ctx.getString(id)

    @Test fun mainPages() {
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        Thread.sleep(2000)
        check("Start")
        tap(s(R.string.settings)); check("Einstellungen")
        tap(s(R.string.printer_settings)); check("Drucker")
        tap(s(R.string.close)); tap(s(R.string.close))
        tap(s(R.string.library)); tap(s(R.string.templates)); Thread.sleep(2000); check("Vorlagen")
        tap(s(R.string.cat_cable)); tap("Cable number with QR"); check("Editor")
        tap(s(R.string.field_format)); check("Reiter Format")
        tap(s(R.string.position)); check("Reiter Position")
        tap(s(R.string.new_short)); tap(s(R.string.kind_rect)); check("Rahmen")
        File(ctx.filesDir, "a11y.txt").writeText(findings.joinToString("\n"))
        assertEquals("", findings.filter { " ERROR " in it }.joinToString("\n"))
    }
}
