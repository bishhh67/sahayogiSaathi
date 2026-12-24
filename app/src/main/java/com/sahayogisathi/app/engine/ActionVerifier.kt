package com.sahayogisathi.app.engine

import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.screen.ScreenProvider
import com.sahayogisathi.app.screen.ScreenSnapshot
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton

data class VerificationResult(
    val verified: Boolean,
    val nepaliMessage: NepaliPhrase,
    val evidence: String,
)

/**
 * Verifies every executed action by waiting briefly for the UI transition and re-reading
 * the active screen. Never announces success without concrete evidence.
 */
@Singleton
class ActionVerifier @Inject constructor(
    private val screenProvider: ScreenProvider,
) {
    var transitionWaitMs: Long = 800L

    suspend fun verifyAppOpened(
        expectedPackages: List<String>,
        appDisplayName: String,
    ): VerificationResult {
        delay(transitionWaitMs)
        val snap = screenProvider.getSnapshot(allowOcrFallback = false)
        val pkg = snap.packageName.lowercase()
        val matched = expectedPackages.any { pkg == it.lowercase() }

        return if (matched) {
            VerificationResult(
                verified = true,
                nepaliMessage = NepaliPhrase(
                    devanagari = "$appDisplayName खुल्यो।",
                    roman = "$appDisplayName khulyo.",
                ),
                evidence = "foreground_package=$pkg",
            )
        } else {
            VerificationResult(
                verified = false,
                nepaliMessage = NepaliPhrase(
                    devanagari = "$appDisplayName खुलेको पक्का गर्न सकिएन। कृपया स्क्रिन हेर्नुहोस् वा फेरि भन्नुहोस्।",
                    roman = "$appDisplayName khuleko pakka garna sakiyena. Kripaya screen hernuhos wa pheri bhannuhos.",
                ),
                evidence = "expected=$expectedPackages actual=$pkg",
            )
        }
    }

    suspend fun verifyCallStarted(contactLabel: String): VerificationResult {
        delay(transitionWaitMs + 400L)
        val snap = screenProvider.getSnapshot(allowOcrFallback = false)
        val pkg = snap.packageName.lowercase()
        val labels = snap.nodes.map { it.primaryLabel.lowercase() }

        val hasCallIndicator = labels.any { label ->
            CALL_ACTIVE_INDICATORS.any { indicator -> label.contains(indicator) }
        }
        val isDialerOrCallPackage = DIALER_PACKAGE_HINTS.any { pkg.contains(it) }

        return if (hasCallIndicator || isDialerOrCallPackage) {
            VerificationResult(
                verified = true,
                nepaliMessage = NepaliPhrase(
                    devanagari = "$contactLabel लाई कल लाग्यो।",
                    roman = "$contactLabel lai call lagyo.",
                ),
                evidence = "call_indicator=$hasCallIndicator pkg=$pkg",
            )
        } else {
            VerificationResult(
                verified = false,
                nepaliMessage = NepaliPhrase(
                    devanagari = "कल सुरु भएको पक्का भएन। कृपया स्क्रिन हेर्नुहोस् वा फेरि प्रयास गर्नुहोस्।",
                    roman = "Call suru bhayeko pakka bhayena. Kripaya screen hernuhos wa pheri prayas garnuhos.",
                ),
                evidence = "no_call_indicator pkg=$pkg",
            )
        }
    }

    suspend fun verifyScreenChanged(
        before: ScreenSnapshot,
        actionDescriptionNepali: String,
    ): VerificationResult {
        delay(transitionWaitMs)
        val after = screenProvider.getSnapshot(allowOcrFallback = false)
        val packageChanged = after.packageName != before.packageName && after.packageName.isNotBlank()
        val contentChanged = after.nodes.map { it.primaryLabel } != before.nodes.map { it.primaryLabel }

        return if (packageChanged || contentChanged) {
            VerificationResult(
                verified = true,
                nepaliMessage = NepaliPhrase(
                    devanagari = "$actionDescriptionNepali भयो।",
                    roman = "$actionDescriptionNepali bhayo.",
                ),
                evidence = "pkgChanged=$packageChanged contentChanged=$contentChanged",
            )
        } else {
            VerificationResult(
                verified = false,
                nepaliMessage = NepaliPhrase(
                    devanagari = "स्क्रिन बदलिएको देखिएन। कृपया फेरि प्रयास गर्नुहोस्।",
                    roman = "Screen badliyeko dekhiyena. Kripaya pheri prayas garnuhos.",
                ),
                evidence = "no_change",
            )
        }
    }

    companion object {
        private val CALL_ACTIVE_INDICATORS = listOf(
            "end call",
            "calling",
            "ringing",
            "dialing",
            "hang up",
            "speaker",
            "mute",
            "00:",
            "कल काट्नुहोस्",
        )
        private val DIALER_PACKAGE_HINTS = listOf(
            "dialer",
            "telecom",
            "incallui",
            "phone",
        )
    }
}
