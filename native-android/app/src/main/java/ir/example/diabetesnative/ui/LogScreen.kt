package ir.example.diabetesnative.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ir.example.diabetesnative.data.CompanionPermissions
import ir.example.diabetesnative.domain.DomainEntry
import ir.example.diabetesnative.domain.JalaliCalendar
import ir.example.diabetesnative.domain.MealKey
import ir.example.diabetesnative.domain.PersianDigits
import ir.example.diabetesnative.domain.Standards

@Composable
fun LogScreen(
    state: MainUiState,
    onConfirmPending: (String, Boolean) -> Unit,
    onDeleteEntry: (DomainEntry) -> Unit
) {
    val grouped = remember(state.entries) {
        state.entries.groupBy { JalaliCalendar.formatJalaliWithWeekday(JalaliCalendar.parseIsoMs(it.occurredAt) ?: 0L) }
    }

    if (state.entries.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("هنوز موردی در دفتر ثبت نشده است.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        grouped.forEach { (dayLabel, itemsOfDay) ->
            item(key = "hdr:$dayLabel") {
                Text(
                    text = dayLabel,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            items(itemsOfDay, key = { it.id }) { e ->
                val canDelete = CompanionPermissions.canDeleteEntry(state.role, e.status)
                SectionCard(
                    containerColor = if (e.status == "pending") WarnAmberBg else MaterialTheme.colorScheme.surface
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val title = when (e.kind) {
                                "glucose" -> "قند خون: ${e.glucose?.let { PersianDigits.faNumber(it, 0) } ?: "—"}"
                                "basal" -> "انسولین پایه: ${e.basalUnits?.let { PersianDigits.faNumber(it, 2) } ?: "—"} واحد"
                                "hypo" -> "افت قند (${e.glucose?.let { PersianDigits.faNumber(it, 0) } ?: "—"}" +
                                    (e.finalGlucose?.let { " ← ${PersianDigits.faNumber(it, 0)}" } ?: "") + ")"
                                "meal" -> "${MealKey.fromString(e.meal).fa}: ${e.foodUnits?.let { PersianDigits.faNumber(it, 2) } ?: "۰"} واحد غذا"
                                else -> e.label.ifBlank { "یادداشت" }
                            }
                            Text(title, fontWeight = FontWeight.Bold)
                            Text(
                                text = "ساعت ${JalaliCalendar.formatTehranTimeFa(e.occurredAt)}" +
                                    if (e.label.isNotBlank() && e.kind == "glucose") " • ${e.label}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (e.kind == "meal") {
                                val st = when (e.status) {
                                    "injected" -> "تزریق‌شده (${PersianDigits.faNumber(e.actualUnits ?: e.finalUnits ?: 0.0, 2)} واحد)"
                                    "no_insulin" -> "بدون انسولین"
                                    "not_injected" -> "تزریق‌نشده"
                                    "pending" -> "در انتظار تأیید تزریق"
                                    else -> e.status
                                }
                                Text(st, style = MaterialTheme.typography.bodySmall)
                                if (e.items.isNotEmpty()) {
                                    Text(
                                        e.items.joinToString("، ") { "${it.name} (${it.amountLabel})" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (!e.ketoneResult.isNullOrBlank()) {
                                Text("کتون: ${Standards.ketoneLabelFa(e.ketoneResult)}", style = MaterialTheme.typography.bodySmall, color = WarnAmber)
                            }
                            if (e.sickDay) {
                                Text("روز بیماری", style = MaterialTheme.typography.bodySmall, color = WarnAmber)
                            }
                            if (e.note.isNotBlank()) {
                                Text(e.note, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (canDelete) {
                            IconButton(onClick = { onDeleteEntry(e) }) {
                                Icon(Icons.Filled.Delete, contentDescription = "حذف")
                            }
                        }
                    }

                    // R1: Companion use & manager can confirm pending meal with «زدم» / «نزدم»
                    if (e.kind == "meal" && e.status == "pending" && CompanionPermissions.canConfirmPendingMeal(state.role)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PrimaryTouchButton("زدم", onClick = { onConfirmPending(e.id, true) }, modifier = Modifier.weight(1f))
                            SecondaryTouchButton("نزدم", onClick = { onConfirmPending(e.id, false) }, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
