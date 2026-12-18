package groot.mobile.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

/** `viewModel(factory = factory { MyViewModel(repo) })`. */
inline fun <reified T : ViewModel> factory(crossinline create: () -> T): ViewModelProvider.Factory =
    viewModelFactory { initializer { create() } }
