package com.ricardo.mengfuqiao

import android.app.Application
import android.content.Context
import com.ricardo.mengfuqiao.data.db.LaClaveDatabase
import com.ricardo.mengfuqiao.data.prefs.AppPreferencesRepo
import com.ricardo.mengfuqiao.data.vault.VaultRepository

/**
 * 离线安全密码管理器 Application 入口（进程级单例宿主，避免多实例 DataStore/Room 冲突）
 */
class LaClaveApp : Application() {

    val database: LaClaveDatabase by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        LaClaveDatabase.getInstance(this)
    }

    val prefsRepo: AppPreferencesRepo by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AppPreferencesRepo(this)
    }

    val vaultRepo: VaultRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        VaultRepository(database.vaultDao(), database.vaultEntryUriDao(), database)
    }


    companion object {
        fun from(context: Context): LaClaveApp = context.applicationContext as LaClaveApp
    }
}

