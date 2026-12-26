package com.example.accidentdetection.utils;

import android.text.Editable;
import android.text.TextWatcher;

/** Short way to react when the text of a box changes. */
public final class Watchers {

    private Watchers() { }

    public static TextWatcher after(Runnable action) {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { action.run(); }
        };
    }
}
