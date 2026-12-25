package org.koin.baselineprofile.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.koin.android.ext.android.get
import org.koin.android.ext.android.inject
import org.koin.android.scope.AndroidScopeComponent
import org.koin.androidx.scope.activityScope
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import org.koin.core.scope.Scope

class MainActivity : ComponentActivity(), AndroidScopeComponent {

    override val scope: Scope by activityScope()

    private val repository: GreetingRepository by inject()
    private val scopedTracker: ScopedTracker by inject()
    private val mainViewModel: MainViewModel by viewModel { parametersOf("activity") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val startupSummary = "${repository.greeting()}|${scopedTracker.label()}|${mainViewModel.summary()}"
        setContent {
            MainScreen(
                startupSummary = startupSummary,
                onResolveMore = {
                    val qualified: String = get(qualifier = qualifiedTag)
                    val formatter: ParameterFormatter = get { parametersOf("click") }
                    formatter.format(qualified)
                },
            )
        }
    }
}

@Composable
private fun MainScreen(
    startupSummary: String,
    onResolveMore: () -> String,
) {
    val composeRepo: GreetingRepository = koinInject()
    val composeFormatter: ParameterFormatter = koinInject { parametersOf("compose") }
    val composeViewModel: ComposeViewModel = koinViewModel()
    var status by remember { mutableStateOf("ready") }

    Column {
        BasicText(text = status)
        BasicText(text = startupSummary)
        BasicText(text = composeFormatter.format(composeRepo.greeting()))
        BasicText(text = composeViewModel.label())
        BasicText(
            text = "resolve_more",
            modifier = androidx.compose.ui.Modifier.clickable {
                status = "resolved:${onResolveMore()}"
            },
        )
    }
}
