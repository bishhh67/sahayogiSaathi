package com.example.sahayogi_sathi.voice

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import com.example.sahayogi_sathi.contacts.ContactMatchResult
import com.example.sahayogi_sathi.contacts.ContactMatcher
import com.example.sahayogi_sathi.contacts.PhoneContact
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class FamilyRelation(
    val nepaliLabel: String,
    val englishLabel: String,
    internal val aliases: Set<String>,
) {
    SON("छोरा", "son", setOf("son", "chora", "chhoro", "छोरा")),
    DAUGHTER("छोरी", "daughter", setOf("daughter", "chhori", "chori", "छोरी")),
    GRANDSON("नाति", "grandson", setOf("grandson", "nati", "नाति")),
    GRANDDAUGHTER("नातिनी", "granddaughter", setOf("granddaughter", "natini", "नातिनी")),
    DAUGHTER_IN_LAW("बुहारी", "daughter-in-law", setOf("daughter in law", "daughter-in-law", "buhari", "बुहारी")),
    OLDER_BROTHER("दाइ", "older brother", setOf("older brother", "dai", "daju", "दाइ", "दाजु")),
    BROTHER("भाइ", "brother", setOf("brother", "bhai", "भाइ")),
    OLDER_SISTER("दिदी", "older sister", setOf("older sister", "didi", "दिदी")),
    YOUNGER_SISTER("बहिनी", "younger sister", setOf("younger sister", "bahini", "बहिनी")),
    MOTHER("आमा", "mother", setOf("mother", "mom", "aama", "ama", "आमा")),
    FATHER("बुबा", "father", setOf("father", "dad", "buba", "buwa", "बुबा", "बुवा")),
    HUSBAND("श्रीमान्", "husband", setOf("husband", "sriman", "श्रीमान", "श्रीमान्")),
    WIFE("श्रीमती", "wife", setOf("wife", "srimati", "श्रीमती"));

    companion object {
        fun fromValue(value: String): FamilyRelation? {
            val normalized = normalizeRelationText(value)
            return entries.firstOrNull { relation ->
                relation.aliases.any { alias -> normalizeRelationText(alias) == normalized }
            }
        }

        private fun normalizeRelationText(value: String): String = value
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
    }
}

object FamilyRelationParser {
    private val tokenPunctuation = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    fun findInTranscript(transcript: String): FamilyRelation? {
        val tokens = transcript.lowercase(Locale.ROOT)
            .replace(tokenPunctuation, " ")
            .split(Regex("\\s+"))
            .filter(String::isNotBlank)
            .map(::stripPostposition)
        val normalized = tokens.toSet()
        val transcriptWords = tokens.joinToString(" ")
        return FamilyRelation.entries
            .flatMap { relation ->
                relation.aliases.mapNotNull { alias ->
                    val aliasTokens = alias.split(' ')
                    val matches = if (aliasTokens.size == 1) {
                        aliasTokens.single() in normalized
                    } else {
                        transcriptWords.contains(alias)
                    }
                    if (matches) relation to aliasTokens.size else null
                }
            }
            .maxByOrNull { it.second }
            ?.first
    }

    private fun stripPostposition(token: String): String = when {
        token.endsWith("लाई") && token.length > 3 -> token.removeSuffix("लाई")
        token.endsWith("lai") && token.length > 4 -> token.removeSuffix("lai")
        else -> token
    }
}

data class RememberedFamilyRelation(
    val relation: FamilyRelation,
    val contactName: String,
)

interface FamilyRelationStorage {
    fun all(): List<RememberedFamilyRelation>
    fun remember(relation: FamilyRelation, contactName: String)
    fun forget(relation: FamilyRelation, contactName: String)
}

class SharedPreferencesFamilyRelationStorage(context: Context) : FamilyRelationStorage {
    private val preferences: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    override fun all(): List<RememberedFamilyRelation> = decode(preferences.getString(KEY_ENTRIES, null))

    override fun remember(relation: FamilyRelation, contactName: String) {
        val cleanName = normalizeName(contactName)
        if (cleanName.isBlank()) return
        val updated = all().filterNot {
            it.relation == relation && it.contactName.equals(cleanName, ignoreCase = true)
        } + RememberedFamilyRelation(relation, cleanName)
        save(updated)
    }

    override fun forget(relation: FamilyRelation, contactName: String) {
        val updated = all().filterNot {
            it.relation == relation && it.contactName.equals(contactName.trim(), ignoreCase = true)
        }
        save(updated)
    }

    fun update(
        entry: RememberedFamilyRelation,
        newRelation: FamilyRelation,
        newName: String,
    ) {
        forget(entry.relation, entry.contactName)
        remember(newRelation, newName)
    }

    private fun save(entries: List<RememberedFamilyRelation>) {
        preferences.edit { putString(KEY_ENTRIES, encode(entries)) }
    }

    companion object {
        private const val PREFERENCES_NAME = "family_relation_memory"
        private const val KEY_ENTRIES = "relations"
        private const val TAG = "FamilyRelationMemory"
        private val multipleSpaces = Regex("\\s+")

        internal fun encode(entries: List<RememberedFamilyRelation>): String = JSONArray().apply {
            entries.forEach { entry ->
                put(
                    JSONObject().apply {
                        put("relation", entry.relation.name)
                        put("contactName", normalizeName(entry.contactName))
                    },
                )
            }
        }.toString()

        internal fun decode(rawJson: String?): List<RememberedFamilyRelation> {
            if (rawJson.isNullOrBlank()) return emptyList()
            return try {
                val array = JSONArray(rawJson)
                buildList {
                    for (index in 0 until array.length()) {
                        val item = array.optJSONObject(index) ?: continue
                        val relation = runCatching {
                            FamilyRelation.valueOf(item.optString("relation"))
                        }.getOrNull() ?: continue
                        val name = normalizeName(item.optString("contactName"))
                        if (name.isNotBlank()) add(RememberedFamilyRelation(relation, name))
                    }
                }.distinctBy { it.relation to it.contactName.lowercase(Locale.ROOT) }
            } catch (e: JSONException) {
                Log.w(TAG, "Could not decode saved family relations", e)
                emptyList()
            }
        }

        private fun normalizeName(name: String): String = name.trim().replace(multipleSpaces, " ")
    }
}

sealed interface FamilyRelationResolution {
    data class AskForName(val relation: FamilyRelation) : FamilyRelationResolution
    data class Confirm(
        val relation: FamilyRelation,
        val contactName: String,
        val remembered: Boolean,
    ) : FamilyRelationResolution
    data class ChooseRemembered(
        val relation: FamilyRelation,
        val names: List<String>,
    ) : FamilyRelationResolution
    data class ChooseContacts(
        val relation: FamilyRelation,
        val contacts: List<PhoneContact>,
        val totalCount: Int,
    ) : FamilyRelationResolution
    data class NoContact(val relation: FamilyRelation, val spokenName: String) : FamilyRelationResolution
}

class FamilyRelationWorkflow(private val storage: FamilyRelationStorage) {
    fun begin(relation: FamilyRelation): FamilyRelationResolution {
        val names = storage.all()
            .filter { it.relation == relation }
            .map(RememberedFamilyRelation::contactName)
            .distinctBy { it.lowercase(Locale.ROOT) }
        return when (names.size) {
            0 -> FamilyRelationResolution.AskForName(relation)
            1 -> FamilyRelationResolution.Confirm(relation, names.single(), remembered = true)
            else -> FamilyRelationResolution.ChooseRemembered(relation, names)
        }
    }

    fun matchSpokenName(
        relation: FamilyRelation,
        alternatives: List<String>,
        contacts: List<PhoneContact>,
    ): FamilyRelationResolution {
        val guesses = alternatives.flatMap { alternative ->
            listOf(NepaliIntentParser.extractContactNamePublic(alternative), alternative)
        }.map(String::trim).filter(String::isNotBlank).distinct()
        return when (val result = ContactMatcher.match(guesses, contacts)) {
            is ContactMatchResult.Unique -> FamilyRelationResolution.Confirm(
                relation,
                result.contact.displayName,
                remembered = false,
            )
            is ContactMatchResult.Multiple -> FamilyRelationResolution.ChooseContacts(
                relation,
                result.contacts,
                result.totalCount,
            )
            ContactMatchResult.NoMatch -> FamilyRelationResolution.NoContact(
                relation,
                alternatives.firstOrNull().orEmpty(),
            )
        }
    }

    fun chooseRemembered(
        choice: FamilyRelationResolution.ChooseRemembered,
        alternatives: List<String>,
    ): FamilyRelationResolution? {
        val candidates = choice.names.mapIndexed { index, name ->
            PhoneContact(id = index + 1L, displayName = name, phoneNumber = "")
        }
        val selected = ContactMatcher.selectFromSpeech(withOrdinals(alternatives), candidates)
            ?: return null
        return FamilyRelationResolution.Confirm(choice.relation, selected.displayName, remembered = true)
    }

    fun chooseContact(
        choice: FamilyRelationResolution.ChooseContacts,
        alternatives: List<String>,
    ): FamilyRelationResolution? {
        val selected = ContactMatcher.selectFromSpeech(withOrdinals(alternatives), choice.contacts)
            ?: return null
        return FamilyRelationResolution.Confirm(
            choice.relation,
            selected.displayName,
            remembered = false,
        )
    }

    fun confirm(resolution: FamilyRelationResolution.Confirm, accepted: Boolean) {
        if (accepted) storage.remember(resolution.relation, resolution.contactName)
    }

    fun forget(resolution: FamilyRelationResolution.Confirm) {
        storage.forget(resolution.relation, resolution.contactName)
    }

    private fun withOrdinals(alternatives: List<String>): List<String> = alternatives + alternatives.mapNotNull { phrase ->
        val normalized = phrase.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ")
            .trim()
        when (normalized) {
            "पहिलो", "पहिलो हो", "first", "one", "1", "एक" -> "first"
            "दोस्रो", "second", "two", "2", "दुई" -> "second"
            "तेस्रो", "third", "three", "3", "तीन" -> "third"
            else -> null
        }
    }
}
