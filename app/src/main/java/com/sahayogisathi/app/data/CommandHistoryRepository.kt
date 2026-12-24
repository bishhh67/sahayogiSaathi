package com.sahayogisathi.app.data

import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CommandHistoryRepository @Inject constructor(
    private val dao: CommandHistoryDao,
) {
    fun observeRecent(limit: Int = 20): Flow<List<CommandHistoryEntity>> = dao.observeRecent(limit)

    suspend fun record(utterance: String, intentName: String, succeeded: Boolean) {
        dao.insert(
            CommandHistoryEntity(
                utterance = utterance.take(120),
                intentName = intentName,
                succeeded = succeeded,
            ),
        )
    }

    suspend fun clearAll() = dao.clearAll()
}
