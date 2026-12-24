# The Shizuku server loads the UserService by class name in a separate process and calls its
# no-arg constructor. Nothing in the app instantiates it, so without this rule R8 merges it into
# the AIDL Stub as an abstract class with no constructor and the service can never start.
-keep class com.explorer.fileexplorer.core.storage.ShizukuShellService {
    public <init>();
    public java.lang.String execute(java.lang.String, long);
}
