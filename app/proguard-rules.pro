# Keep NotificationListenerService, Receiver, and Activity intact
-keep class com.thaitrungtin.docthongbao.service.NotificationReaderService { *; }
-keep class com.thaitrungtin.docthongbao.service.BootRebindReceiver { *; }
-keep class com.thaitrungtin.docthongbao.ui.MainActivity { *; }
