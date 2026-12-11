package com.example

import android.app.Application
import com.example.data.AppDatabase
import com.example.data.GuardPreferences
import com.example.data.PulseCoreRepository
import com.example.service.GuardNotificationHelper

class PulseCoreApplication : Application() {
  val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
  val repository: PulseCoreRepository by lazy { PulseCoreRepository(database.pulseCoreDao()) }
  val guardPreferences: GuardPreferences by lazy { GuardPreferences(this) }

  override fun onCreate() {
    super.onCreate()
    GuardNotificationHelper.ensureChannels(this)
  }
}
