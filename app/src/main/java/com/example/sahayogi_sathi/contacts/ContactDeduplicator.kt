package com.example.sahayogi_sathi.contacts

import java.util.Locale

object ContactDeduplicator {

    fun merge(contacts: List<PhoneContact>): List<PhoneContact> {
        if (contacts.size < 2) return contacts

        val parents = IntArray(contacts.size) { it }
        val ranks = IntArray(contacts.size)
        fun root(index: Int): Int {
            if (parents[index] != index) parents[index] = root(parents[index])
            return parents[index]
        }

        fun join(first: Int, second: Int) {
            val firstRoot = root(first)
            val secondRoot = root(second)
            if (firstRoot == secondRoot) return
            when {
                ranks[firstRoot] < ranks[secondRoot] -> parents[firstRoot] = secondRoot
                ranks[firstRoot] > ranks[secondRoot] -> parents[secondRoot] = firstRoot
                else -> {
                    parents[secondRoot] = firstRoot
                    ranks[firstRoot]++
                }
            }
        }

        val firstById = mutableMapOf<Long, Int>()
        val firstByNumber = mutableMapOf<String, Int>()
        val firstByName = mutableMapOf<String, Int>()
        contacts.forEachIndexed { index, contact ->
            firstById[contact.id]?.let { join(index, it) } ?: run {
                firstById[contact.id] = index
            }

            val normalizedName = normalizeName(contact.displayName)
            if (normalizedName.isNotEmpty()) {
                firstByName[normalizedName]?.let { join(index, it) } ?: run {
                    firstByName[normalizedName] = index
                }
            }

            (contact.phoneNumbers + contact.phoneNumber)
                .map(PhoneNumberNormalizer::normalize)
                .filter(String::isNotEmpty)
                .distinct()
                .forEach { normalizedNumber ->
                    firstByNumber[normalizedNumber]?.let { join(index, it) } ?: run {
                        firstByNumber[normalizedNumber] = index
                    }
                }
        }

        return contacts.indices
            .groupBy(::root)
            .values
            .map { indices ->
                val members = indices.map(contacts::get)
                val mergedNumbers = linkedMapOf<String, String>()
                members.forEach { contact ->
                    (contact.phoneNumbers + contact.phoneNumber).forEach { number ->
                        val normalized = PhoneNumberNormalizer.normalize(number)
                        val key = normalized.ifBlank { "raw:${number.trim()}" }
                        if (number.isNotBlank()) mergedNumbers.putIfAbsent(key, number.trim())
                    }
                }
                val numbers = mergedNumbers.values.toList()
                PhoneContact(
                    id = members.minOf(PhoneContact::id),
                    displayName = members.firstOrNull { it.displayName.isNotBlank() }
                        ?.displayName
                        ?.let(::formatDisplayName)
                        .orEmpty(),
                    phoneNumber = members.firstNotNullOfOrNull { it.phoneNumber.takeIf(String::isNotBlank) }
                        ?: numbers.firstOrNull().orEmpty(),
                    phoneNumbers = numbers,
                    firstName = members.firstNotNullOfOrNull { it.firstName.takeIf(String::isNotBlank) }
                        ?.let(::formatDisplayName)
                        .orEmpty(),
                    middleName = members.firstNotNullOfOrNull { it.middleName.takeIf(String::isNotBlank) }
                        ?.let(::formatDisplayName)
                        .orEmpty(),
                    lastName = members.firstNotNullOfOrNull { it.lastName.takeIf(String::isNotBlank) }
                        ?.let(::formatDisplayName)
                        .orEmpty(),
                    nickname = members.firstNotNullOfOrNull { it.nickname.takeIf(String::isNotBlank) }
                        ?.let(::formatDisplayName)
                        .orEmpty(),
                )
            }
            .sortedBy { it.displayName.lowercase(Locale.ROOT) }
    }

    private fun normalizeName(name: String): String = formatDisplayName(name).lowercase(Locale.ROOT)

    private fun formatDisplayName(name: String): String =
        name.trim().replace(MULTIPLE_SPACES, " ")

    private val MULTIPLE_SPACES = Regex("\\s+")
}

object PhoneNumberNormalizer {

    fun normalize(value: String): String {
        var digits = value.filter(Char::isDigit).trimStart('0')
        if (digits.startsWith(NEPAL_COUNTRY_CODE) && digits.length > LOCAL_NUMBER_LENGTH) {
            digits = digits.removePrefix(NEPAL_COUNTRY_CODE)
        }
        return digits.trimStart('0')
    }

    private const val NEPAL_COUNTRY_CODE = "977"
    private const val LOCAL_NUMBER_LENGTH = 10
}
