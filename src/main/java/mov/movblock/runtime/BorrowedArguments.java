package mov.movblock.runtime;

/** Checked virtual copy operations may only receive owned state on a verified concrete class. */
public final class BorrowedArguments {
    private BorrowedArguments() {}

    public static void requireReceiver(
            Class<?> actual, Class<?> declared, String types, String operation) {
        // A concrete declared receiver is part of every verified dispatch set emitted here.
        if (actual == declared) return;
        // Compare defining loaders and descriptor names without loading unused optional classes.
        if (actual.getClassLoader() != declared.getClassLoader()
                || !listed(actual.getName(), types))
            throw new IllegalStateException("Unverified borrowed JOML receiver: " + operation);
    }

    public static void requireStoredReceiver(
            Object receiver, Class<?> declared, String types, String operation) {
        // A null final field keeps its original failure at the eventual virtual call.
        if (receiver != null) requireReceiver(receiver.getClass(), declared, types, operation);
    }

    private static boolean listed(String name, String types) {
        for (int start = 0, end; (end = types.indexOf(';', start)) >= 0; start = end + 1) {
            if (end - start - 1 != name.length()) continue;
            boolean matches = true;
            for (int i = 0; i < name.length(); i++) {
                char character = name.charAt(i);
                if (types.charAt(start + i + 1) != (character == '.' ? '/' : character)) {
                    matches = false;
                    break;
                }
            }
            if (matches) return true;
        }
        return false;
    }
}
