package com.inksheets.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun PagesCategory(state:SheetsState) {
    RehearsalTools(state)
}

@Composable
internal fun PartsCategory(state:SheetsState) {
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
        PartSwitcher(state,Modifier.padding(4.dp))
    }
}
