# Shizuku starts this class by name in its own process.
-keep class com.riyadm.appset.system.ShellService { <init>(...); *; }
-keep interface com.riyadm.appset.system.IShellService { *; }
