# Keep NotificationListenerService, Receiver, and Activity intact
-keep class com.thaitrungtin.docthongbao.service.NotificationReaderService { *; }
-keep class com.thaitrungtin.docthongbao.service.QuickToggleTileService { *; }
-keep class com.thaitrungtin.docthongbao.service.BootRebindReceiver { *; }
-keep class com.thaitrungtin.docthongbao.ui.MainActivity { *; }
-keep class com.thaitrungtin.docthongbao.ui.AppConfigActivity { *; }
-keep class com.thaitrungtin.docthongbao.ui.MediaPopupActivity { *; }
-keep class com.thaitrungtin.docthongbao.ui.AudioOutputPopupActivity { *; }
-keep class com.thaitrungtin.docthongbao.widget.HomeInfoWidgetProvider { *; }
