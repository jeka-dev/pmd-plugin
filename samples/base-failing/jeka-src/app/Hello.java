package app;

import java.util.*;

public class Hello {

    public static void main(String[] args) {
        List<String> names = new ArrayList<>(Arrays.asList(args));
        if (names.isEmpty()) names.add("world");
        for (String name : names) {
            System.out.println("Hello " + name + "!");
        }
    }

}
