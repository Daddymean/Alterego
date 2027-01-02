package com.example.ui

import android.app.Application
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import com.example.util.LocalVaultProfile

/** Holds only the current cloud session's ViewModels and releases them when it ends. */
internal class CloudSessionViewModelStore : ViewModel(), ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
    override val viewModelStore = ViewModelStore()
    private var extras: CreationExtras = CreationExtras.Empty

    private val stopForLocalMode: () -> Unit = { viewModelStore.clear() }

    init {
        LocalVaultProfile.registerCloudSyncStopper(stopForLocalMode)
    }

    fun attach(application: Application) {
        extras = MutableCreationExtras().apply {
            set(ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY, application)
        }
    }

    override val defaultViewModelProviderFactory: ViewModelProvider.Factory
        get() = object : ViewModelProvider.Factory {}

    override val defaultViewModelCreationExtras: CreationExtras
        get() = extras

    override fun onCleared() {
        LocalVaultProfile.unregisterCloudSyncStopper(stopForLocalMode)
        viewModelStore.clear()
        super.onCleared()
    }
}
