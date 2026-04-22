package ru.whstock.app.core.scanner;

import android.os.SystemClock;
import android.view.KeyEvent;

public final class ScannerInputBuffer {
    public interface Listener {
        void onScanDetected(String code);
    }

    private static final long DEFAULT_TIMEOUT_MS = 500L;
    private static final int DEFAULT_MIN_LENGTH = 3;

    private final StringBuilder buffer = new StringBuilder();
    private final Listener listener;
    private long timeoutMs = DEFAULT_TIMEOUT_MS;
    private int minLength = DEFAULT_MIN_LENGTH;
    private long lastInputAt = 0L;
    private boolean treatNumpadEnter = true;
    private boolean treatCrChar = true;
    private boolean treatEscapeSuffix = false;

    public ScannerInputBuffer(Listener listener) {
        this.listener = listener;
    }

    public void setTimeoutMs(long timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public void setMinLength(int minLength) {
        this.minLength = minLength;
    }

    public void setTreatNumpadEnter(boolean treatNumpadEnter) {
        this.treatNumpadEnter = treatNumpadEnter;
    }

    public void setTreatCrChar(boolean treatCrChar) {
        this.treatCrChar = treatCrChar;
    }

    public void setTreatEscapeSuffix(boolean treatEscapeSuffix) {
        this.treatEscapeSuffix = treatEscapeSuffix;
    }

    public boolean onKeyEvent(KeyEvent event) {
        if (event == null || event.getAction() != KeyEvent.ACTION_DOWN) {
            return false;
        }

        final long now = SystemClock.elapsedRealtime();
        if (lastInputAt > 0L && now - lastInputAt > timeoutMs) {
            buffer.setLength(0);
        }
        lastInputAt = now;

        final int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_TAB) {
            submit();
            return true;
        }
        if (treatNumpadEnter && keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            submit();
            return true;
        }
        if (treatEscapeSuffix && keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (buffer.length() > 0) {
                submit();
                return true;
            }
        }
        if (keyCode == KeyEvent.KEYCODE_DEL) {
            if (buffer.length() > 0) {
                buffer.deleteCharAt(buffer.length() - 1);
            }
            return true;
        }

        final char value = (char) event.getUnicodeChar();
        if (treatCrChar && value == '\r') {
            submit();
            return true;
        }
        if (!Character.isISOControl(value) && value != 0) {
            buffer.append(value);
            return true;
        }
        return false;
    }

    public void submitRaw(String raw) {
        if (raw == null) {
            return;
        }
        final String code = raw.trim();
        if (code.length() >= minLength) {
            listener.onScanDetected(code);
        }
    }

    private void submit() {
        final String code = buffer.toString().trim();
        buffer.setLength(0);
        if (code.length() >= minLength) {
            listener.onScanDetected(code);
        }
    }
}
