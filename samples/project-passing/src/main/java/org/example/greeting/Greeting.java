package org.example.greeting;

/**
 * Builds greeting messages.
 */
public final class Greeting {

    private static final String DEFAULT_NAME = "world";

    private Greeting() {
    }

    /**
     * Returns a greeting for the specified name, or for the world if the name is blank.
     */
    public static String of(String name) {
        if (name == null || name.isBlank()) {
            return "Hello " + DEFAULT_NAME + "!";
        }
        String trimmed = name.trim();
        if (trimmed.length() > 42) {
            trimmed = trimmed.substring(0, 42);
        }
        return "Hello " + trimmed + "!";
    }

    /**
     * Prints a greeting for the first argument.
     */
    public static void main(String[] args) {
        System.out.println(of(args.length > 0 ? args[0] : null));
    }

}
