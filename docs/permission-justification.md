# Permission justification

| Permission | Why it is needed | When it is requested |
|---|---|---|
| INTERNET, ACCESS_NETWORK_STATE | Send alerts; show offline warnings | Install time (normal) |
| ACCESS_FINE_LOCATION / ACCESS_COARSE_LOCATION | Attach location to an SOS and to journeys the user chooses to share | At runtime, from the SOS or journey screen, with an explanation first. The app works without it (alerts are sent without location). |
| FOREGROUND_SERVICE, FOREGROUND_SERVICE_LOCATION | Keep sharing location while the screen is off during an active SOS or shared journey. A visible notification is always shown and has a stop action. | Install time; the service only starts after an explicit user action |
| POST_NOTIFICATIONS (Android 13+) | Show alerts from family | At runtime, from the home screen |

Not requested: ACCESS_BACKGROUND_LOCATION, CALL_PHONE (the dialer is opened
with ACTION_DIAL so the user presses call), RECORD_AUDIO, CAMERA, READ_CONTACTS,
SMS permissions.

For Play's foreground service declaration, the location type is used for
"user-initiated location sharing during an emergency or a journey", which must
be described with a short video in the Play Console.
