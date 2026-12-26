package com.example.accidentdetection.ui;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.view.View;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.accidentdetection.R;
import com.example.accidentdetection.model.AuthResponse;
import com.example.accidentdetection.model.LoginRequest;
import com.example.accidentdetection.network.ApiClient;
import com.example.accidentdetection.utils.InputValidator;
import com.example.accidentdetection.utils.LockPolicy;
import com.example.accidentdetection.utils.LoginGuard;
import com.example.accidentdetection.utils.SessionManager;
import com.example.accidentdetection.utils.Watchers;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class LoginPage extends AppCompatActivity {

    private TextInputLayout tilEmail, tilPassword;
    private TextInputEditText etEmail, etPassword;
    private MaterialButton btnLogin;
    private SessionManager session;
    private LoginGuard guard;
    private CountDownTimer lockTimer;
    private boolean locked = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_login_page);   // this file must contain btnSkip
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        session = new SessionManager(this);
        guard = new LoginGuard(this);

        tilEmail = findViewById(R.id.tilEmail);
        tilPassword = findViewById(R.id.tilPassword);
        etEmail = findViewById(R.id.etEmail);
        etPassword = findViewById(R.id.etPassword);
        btnLogin = findViewById(R.id.btnLogin);

        // an error goes away as soon as you start fixing it
        etEmail.addTextChangedListener(Watchers.after(() -> tilEmail.setError(null)));
        etPassword.addTextChangedListener(Watchers.after(() -> {
            if (!locked) tilPassword.setError(null);
        }));

        btnLogin.setOnClickListener(v -> attemptLogin());
        findViewById(R.id.tvRegister).setOnClickListener(v ->
                startActivity(new Intent(this, RegisterPage.class)));

        setupSkipButton();

        long left = guard.remainingLockMs();      // a lock survives closing the app
        if (left > 0) startLockCountdown(left);
    }


    /**
     * The shortcut that skips login exists only in DEBUG builds (installed from Android Studio).
     * A release build hides it, so nobody can walk past the login screen.
     */
    private void setupSkipButton() {
        MaterialButton btnSkip = findViewById(R.id.btnSkip);
        if (btnSkip == null) return;

        boolean debugBuild = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (!debugBuild) {
            btnSkip.setVisibility(View.GONE);
            return;
        }
        btnSkip.setVisibility(View.VISIBLE);
        btnSkip.setOnClickListener(v -> {
            session.saveSession("debug-token", "Test User");
            goToNextScreen();
        });
    }

    private void attemptLogin() {
        tilEmail.setError(null);
        tilPassword.setError(null);

        long lockLeft = guard.remainingLockMs();
        if (lockLeft > 0) {
            startLockCountdown(lockLeft);
            return;
        }

        String email = InputValidator.cleanEmail(etEmail.getText().toString());
        String password = etPassword.getText().toString();

        String emailError = InputValidator.validateEmailFormat(email);
        if (emailError != null) {
            tilEmail.setError(emailError);
            etEmail.requestFocus();
            return;
        }
        if (password.isEmpty()) {
            tilPassword.setError("Enter your password");
            etPassword.requestFocus();
            return;
        }
        if (password.length() > InputValidator.PASSWORD_MAX) {
            tilPassword.setError("That password is too long");
            return;
        }

        setLoading(true);

        ApiClient.get(this)
                .login(new LoginRequest(email, password))
                .enqueue(new Callback<AuthResponse>() {
                    @Override
                    public void onResponse(Call<AuthResponse> call, Response<AuthResponse> res) {
                        if (isFinishing() || isDestroyed()) return;
                        setLoading(false);

                        if (res.isSuccessful() && res.body() != null
                                && res.body().getToken() != null) {
                            guard.reset();
                            session.saveSession(res.body().getToken(), res.body().getName());
                            Toast.makeText(LoginPage.this,
                                    "Welcome, " + session.getUserName(),
                                    Toast.LENGTH_SHORT).show();
                            goToNextScreen();
                        } else if (res.code() == 401 || res.code() == 403) {
                            // Don't reveal which one was wrong
                            if (guard.recordFailure()) {
                                startLockCountdown(guard.remainingLockMs());
                            } else {
                                int left = guard.attemptsLeft();
                                tilPassword.setError("Incorrect email or password ("
                                        + left + (left == 1 ? " attempt" : " attempts") + " left)");
                            }
                        } else {
                            Toast.makeText(LoginPage.this,
                                    "Server error (" + res.code() + "). Try again.",
                                    Toast.LENGTH_LONG).show();
                        }
                    }

                    @Override
                    public void onFailure(Call<AuthResponse> call, Throwable t) {
                        if (isFinishing() || isDestroyed()) return;
                        setLoading(false);
                        Toast.makeText(LoginPage.this,
                                "Cannot reach server. Check your internet connection.",
                                Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void setLoading(boolean loading) {
        btnLogin.setEnabled(!loading && !locked);
        if (!locked) btnLogin.setText(loading ? "LOGGING IN..." : "LOG IN");
    }

    /** After too many wrong passwords the button waits (30 s, then longer each time). */
    private void startLockCountdown(long ms) {
        if (lockTimer != null) lockTimer.cancel();
        locked = true;
        btnLogin.setEnabled(false);
        tilPassword.setError("Too many wrong attempts. Please wait.");
        lockTimer = new CountDownTimer(Math.min(ms, LockPolicy.MAX_MS), 1000) {
            @Override
            public void onTick(long left) {
                btnLogin.setText("TRY AGAIN IN " + ((left + 999) / 1000) + " s");
            }

            @Override
            public void onFinish() {
                locked = false;
                btnLogin.setEnabled(true);
                btnLogin.setText("LOG IN");
                tilPassword.setError(null);
            }
        }.start();
    }

    @Override
    protected void onDestroy() {
        if (lockTimer != null) lockTimer.cancel();
        super.onDestroy();
    }

    private void goToNextScreen() {
        SharedPreferences prefs = getSharedPreferences("app_prefs", MODE_PRIVATE);
        boolean firstLaunch = prefs.getBoolean("first_launch", true);

        Intent intent = new Intent(this,
                firstLaunch ? PermissionActivity.class : MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }
}