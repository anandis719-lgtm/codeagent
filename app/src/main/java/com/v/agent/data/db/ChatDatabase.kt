package com.v.agent.data.db

import androidx.room.*
import com.v.agent.domain.model.ChatMessage
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Query("SELECT * FROM messages WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    fun observe(sessionId: String): Flow<List<ChatMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: ChatMessageEntity)

    @Query("DELETE FROM messages WHERE sessionId = :sessionId")
    suspend fun clear(sessionId: String)
}

@Entity(tableName = "messages", primaryKeys = ["id"])
data class ChatMessageEntity(
    val id: Long,
    val sessionId: String,
    val role: String,
    val content: String,
    val toolCallsJson: String = "[]",
    val toolResultsJson: String = "[]",
    val createdAt: Long,
)

@Database(entities = [ChatMessageEntity::class], version = 1, exportSchema = false)
abstract class ChatDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
}
