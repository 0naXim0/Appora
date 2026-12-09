package com.appora.app.data.repo

import com.appora.app.data.db.ActivityDao
import com.appora.app.data.db.ActivityEntity
import java.util.UUID

class ActivityRepository(private val activityDao: ActivityDao) {

    /** The activity history, newest first; the dedicated screen shows all of it. */
    val recent = activityDao.observeRecent(200)

    suspend fun log(accountId: String?, type: String, title: String, detail: String) {
        activityDao.insert(
            ActivityEntity(
                id = UUID.randomUUID().toString(),
                accountId = accountId,
                type = type,
                title = title,
                detail = detail,
                timestamp = System.currentTimeMillis()
            )
        )
    }

    suspend fun clear() = activityDao.clear()
}
