package dev.vibribbonee.camdump

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** A New 3DS's photos over Wi-Fi: its name and login the first time, then what's new, on its own or when asked. */
@Composable
internal fun WifiDialog(vm: CamViewModel) {
    val known = vm.wifiLogin
    var edit by remember { mutableStateOf(known == null) }
    var name by remember { mutableStateOf(known?.name.orEmpty()) }; var user by remember { mutableStateOf(known?.user.orEmpty()) }; var pass by remember { mutableStateOf(known?.password.orEmpty()) }
    // Refused: the login is there to correct.
    androidx.compose.runtime.LaunchedEffect(vm.wifiRefused) { if (vm.wifiRefused) edit = true }
    fun close() { vm.sfx(Sfx.CLOSE); vm.wifiOpen = false; if (!vm.wifiOn) vm.wifiSays = null }
    AppDialog(onDismissRequest = ::close, title = { Text("New 3DS over Wi-Fi") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("On the 3DS: System Settings → Data Management → microSD Management." + if (edit) " Its name and login are set there." else "", style = MaterialTheme.typography.bodySmall)
            if (edit) {
                val keys = KeyboardOptions(autoCorrectEnabled = false, capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None)
                AppTextField(name, { name = it.filter { c -> c != '\n' }.take(40) }, Modifier.fillMaxWidth(), label = { Text("3DS name") }, keyboardOptions = keys)
                AppTextField(user, { user = it.filter { c -> c != '\n' }.take(40) }, Modifier.fillMaxWidth(), label = { Text("User name") }, keyboardOptions = keys)
                AppTextField(pass, { pass = it.filter { c -> c != '\n' }.take(64) }, Modifier.fillMaxWidth(), label = { Text("Password") }, keyboardOptions = keys.copy(keyboardType = KeyboardType.Password), secret = true)
            } else {
                CheckRow(vm.wifiAuto, { vm.turnWifiAuto(it) }, "Get new photos by itself")
                AppTextButton(shape = btnShape(), enabled = !vm.wifiOn, onClick = { vm.sfx(Sfx.CLICK); edit = true }) { Text("Change ${known?.name.orEmpty()}…") }
            }
            // Always there, so nothing moves when it says something.
            Text(if (vm.wifiOn) vm.busy.orEmpty() else vm.wifiSays.orEmpty(), style = MaterialTheme.typography.bodySmall, minLines = 2)
            if (vm.wifiOn) PxProgress(vm.progress)
            if (edit && known != null) AppTextButton(shape = btnShape(), enabled = !vm.wifiOn, onClick = { vm.sfx(Sfx.DELETED); vm.wifiForget(); name = ""; user = ""; pass = "" },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Forget it") }
        }
    }, confirmButton = {
        if (vm.wifiOn) AppButton(shape = btnShape(), onClick = { vm.wifiStop() }) { Text("Stop") }
        else AppButton(shape = btnShape(), enabled = vm.busy == null && name.isNotBlank(), onClick = {
            if (edit) { vm.wifiConnect(name, user, pass); edit = false } else vm.wifiGet(said = true) }) { Text("Get photos") }
    }, dismissButton = { AppTextButton(shape = btnShape(), onClick = ::close) { Text("Close") } })
}
