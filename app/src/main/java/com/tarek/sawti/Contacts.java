package com.tarek.sawti;

import android.content.Context;
import android.database.Cursor;
import android.provider.ContactsContract;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the phone's own contacts so the model never has to invent a name.
 * Names are matched with Arabic-aware normalisation (أ/ا، ة/ه، ى/ي، تشكيل).
 */
final class Contacts {

    private Contacts() {
    }

    static final class Person {
        final String name;
        final String number;

        Person(String name, String number) {
            this.name = name;
            this.number = number;
        }
    }

    /** Up to {@code limit} distinct display names, for the model's closed list. */
    static List<String> names(Context c, int limit) {
        List<String> out = new ArrayList<>();
        Map<String, Boolean> seen = new LinkedHashMap<>();
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME},
                    null, null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC");
            if (cur == null) return out;
            while (cur.moveToNext() && out.size() < limit) {
                String n = cur.getString(0);
                if (n == null || n.trim().isEmpty()) continue;
                n = n.trim();
                if (seen.put(n, Boolean.TRUE) == null) {
                    out.add(n);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable ignored) { }
        }
        return out;
    }

    /**
     * Finds the phone numbers of one contact. Exact normalised match wins; a unique
     * prefix match is accepted; anything ambiguous returns an empty list so the caller
     * asks instead of guessing.
     */
    static List<Person> find(Context c, String wanted) {
        List<Person> exact = new ArrayList<>();
        List<Person> prefix = new ArrayList<>();
        String w = Cmd.norm(wanted);
        if (w.isEmpty()) return exact;
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER},
                    null, null, null);
            if (cur == null) return exact;
            while (cur.moveToNext()) {
                String n = cur.getString(0);
                String num = cur.getString(1);
                if (n == null || num == null) continue;
                String norm = Cmd.norm(n);
                if (norm.equals(w)) {
                    exact.add(new Person(n.trim(), num.trim()));
                } else if (norm.startsWith(w) || norm.contains(" " + w)) {
                    prefix.add(new Person(n.trim(), num.trim()));
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable ignored) { }
        }
        if (!exact.isEmpty()) return exact;
        // a prefix match is only trusted when it points at a single person
        Map<String, Boolean> distinct = new LinkedHashMap<>();
        for (Person p : prefix) distinct.put(Cmd.norm(p.name), Boolean.TRUE);
        if (distinct.size() == 1) return prefix;
        return new ArrayList<>();
    }
}
