package com.appora.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.appora.app.ApporaApp
import com.appora.app.di.AppContainer

@Composable
fun rememberContainer(): AppContainer =
    (LocalContext.current.applicationContext as ApporaApp).container

@Composable
inline fun <reified VM : ViewModel> appViewModel(
    key: String? = null,
    crossinline create: (AppContainer) -> VM
): VM {
    val container = rememberContainer()
    return viewModel(
        key = key,
        factory = viewModelFactory {
            initializer { create(container) }
        }
    )
}

@Composable
inline fun <reified VM : ViewModel> appViewModelWithSavedState(
    key: String? = null,
    crossinline create: (AppContainer, SavedStateHandle) -> VM
): VM {
    val container = rememberContainer()
    return viewModel(
        key = key,
        factory = viewModelFactory {
            initializer { create(container, createSavedStateHandle()) }
        }
    )
}
