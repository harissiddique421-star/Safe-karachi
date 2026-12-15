package pk.safekarachi.app.core.navigation

import kotlinx.serialization.Serializable

@Serializable data object HomeRoute
@Serializable data object FamilyRoute
@Serializable data object JourneyRoute
@Serializable data object MedicalRoute
@Serializable data object ProfileRoute
@Serializable data class SosRoute(val startCountdown: Boolean = true)
@Serializable data class IncidentRoute(val incidentId: String)
@Serializable data class AlertRoute(val incidentId: String)
@Serializable data object DirectoryRoute
@Serializable data object BloodRoute
@Serializable data object FirstAidRoute
@Serializable data object PrivacyRoute
@Serializable data object HistoryRoute
