package com.example.accidentdetection.ui;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.accidentdetection.R;
import com.example.accidentdetection.model.AvailabilityResponse;
import com.example.accidentdetection.model.RegisterRequest;
import com.example.accidentdetection.network.ApiClient;
import com.example.accidentdetection.network.ApiErrors;
import com.example.accidentdetection.utils.InputValidator;
import com.example.accidentdetection.utils.Watchers;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * Create an account. Every field is checked when you leave it and again when you tap REGISTER.
 * Name, email and phone must also be unused: only the server knows that, so it is asked as soon
 * as a field looks valid, and answers again at REGISTER (HTTP 409).
 */
public class RegisterPage extends AppCompatActivity {

    private TextInputLayout tilName, tilEmail, tilPhone, tilPassword, tilConfirm;
    private TextInputEditText etName, etEmail, etPhone, etPassword, etConfirm;
    private MaterialButton btnRegister;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_register_page);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        tilName = findViewById(R.id.tilName);
        tilEmail = findViewById(R.id.tilEmail);
        tilPhone = findViewById(R.id.tilPhone);
        tilPassword = findViewById(R.id.tilPassword);
        tilConfirm = findViewById(R.id.tilConfirm);

        etName = findViewById(R.id.etName);
        etEmail = findViewById(R.id.etEmail);
        etPhone = findViewById(R.id.etPhone);
        etPassword = findViewById(R.id.etPassword);
        etConfirm = findViewById(R.id.etConfirm);

        btnRegister = findViewById(R.id.btnRegister);
        TextView tvLogin = findViewById(R.id.tvLogin);

        // An error goes away as soon as you start fixing it
        etName.addTextChangedListener(Watchers.after(() -> tilName.setError(null)));
        etEmail.addTextChangedListener(Watchers.after(() -> tilEmail.setError(null)));
        etPhone.addTextChangedListener(Watchers.after(() -> tilPhone.setError(null)));
        etConfirm.addTextChangedListener(Watchers.after(() -> tilConfirm.setError(null)));
        etPassword.addTextChangedListener(Watchers.after(this::updatePasswordHelper));
        updatePasswordHelper();

        // Check a field when you leave it, then ask the server if the value is free
        etName.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus && checkName()) checkAvailability("name", InputValidator.cleanName(text(etName)));
        });
        etEmail.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus && checkEmail()) checkAvailability("email", InputValidator.cleanEmail(text(etEmail)));
        });
        etPhone.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus && checkPhone()) checkAvailability("phone", text(etPhone).trim());
        });
        etPassword.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) checkPassword();
        });
        etConfirm.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) checkConfirm();
        });

        btnRegister.setOnClickListener(v -> attemptRegister());
        tvLogin.setOnClickListener(v -> finish());
    }

    // ------------------------------------------------------------------
    // Field checks
    // ------------------------------------------------------------------

    private static String text(TextInputEditText field) {
        return field.getText() == null ? "" : field.getText().toString();
    }

    private boolean checkName() {
        String error = InputValidator.validateName(text(etName));
        tilName.setError(error);
        return error == null;
    }

    private boolean checkEmail() {
        String error = InputValidator.validateEmail(text(etEmail));
        tilEmail.setError(error);
        return error == null;
    }

    private boolean checkPhone() {
        String error = InputValidator.validatePhone(text(etPhone));
        tilPhone.setError(error);
        return error == null;
    }

    private boolean checkPassword() {
        String error = InputValidator.validatePassword(text(etPassword),
                text(etName), text(etEmail), text(etPhone).trim());
        tilPassword.setError(error);
        return error == null;
    }

    private boolean checkConfirm() {
        boolean same = text(etConfirm).equals(text(etPassword));
        tilConfirm.setError(same ? null : "Passwords do not match");
        return same;
    }

    private void updatePasswordHelper() {
        tilPassword.setError(null);
        String pw = text(etPassword);
        tilPassword.setHelperText(pw.isEmpty()
                ? "At least 8 characters, with a letter and a number"
                : "Strength: " + InputValidator.strengthLabel(InputValidator.passwordStrength(pw)));
    }

    // ------------------------------------------------------------------
    // Is the value already used? (answered by the server)
    // ------------------------------------------------------------------

    private void checkAvailability(final String field, final String value) {
        ApiClient.get(this)
                .availability(field.equals("name") ? value : null,
                        field.equals("email") ? value : null,
                        field.equals("phone") ? value : null)
                .enqueue(new Callback<AvailabilityResponse>() {
                    @Override
                    public void onResponse(Call<AvailabilityResponse> call, Response<AvailabilityResponse> res) {
                        if (isFinishing() || isDestroyed()) return;
                        if (!res.isSuccessful() || res.body() == null) return;   // no server: stay quiet
                        AvailabilityResponse a = res.body();

                        // ignore an old answer if the text has changed since
                        if (field.equals("name") && a.nameTaken
                                && value.equals(InputValidator.cleanName(text(etName)))) {
                            tilName.setError("This name is already taken. Add your surname or an initial.");
                        } else if (field.equals("email") && a.emailTaken
                                && value.equals(InputValidator.cleanEmail(text(etEmail)))) {
                            tilEmail.setError("This email is already registered. Try logging in.");
                        } else if (field.equals("phone") && a.phoneTaken
                                && value.equals(text(etPhone).trim())) {
                            tilPhone.setError("This number is already registered.");
                        }
                    }

                    @Override
                    public void onFailure(Call<AvailabilityResponse> call, Throwable t) {
                        // the check is a convenience; REGISTER asks the server again
                    }
                });
    }

    // ------------------------------------------------------------------
    // Register
    // ------------------------------------------------------------------

    private void attemptRegister() {
        View firstProblem = null;
        if (!checkName()) firstProblem = etName;
        if (!checkEmail() && firstProblem == null) firstProblem = etEmail;
        if (!checkPhone() && firstProblem == null) firstProblem = etPhone;
        if (!checkPassword() && firstProblem == null) firstProblem = etPassword;
        if (!checkConfirm() && firstProblem == null) firstProblem = etConfirm;
        if (firstProblem != null) {
            firstProblem.requestFocus();
            return;
        }

        // Send the cleaned values, so "  Aditya@Gmail.COM " and "aditya@gmail.com" are one account
        final String name = InputValidator.cleanName(text(etName));
        final String email = InputValidator.cleanEmail(text(etEmail));
        final String phone = text(etPhone).trim();
        final String password = text(etPassword);

        setLoading(true);

        ApiClient.get(this)
                .register(new RegisterRequest(name, email, phone, password))
                .enqueue(new Callback<Void>() {
                    @Override
                    public void onResponse(Call<Void> call, Response<Void> res) {
                        if (isFinishing() || isDestroyed()) return;
                        setLoading(false);

                        if (res.isSuccessful()) {
                            Toast.makeText(RegisterPage.this,
                                    "Account created. Please log in.", Toast.LENGTH_LONG).show();
                            finish();                       // back to Login
                        } else if (res.code() == 409 || res.code() == 400) {
                            showServerProblem(ApiErrors.read(res), res.code());
                        } else {
                            Toast.makeText(RegisterPage.this,
                                    "Registration failed (" + res.code() + ")",
                                    Toast.LENGTH_LONG).show();
                        }
                    }

                    @Override
                    public void onFailure(Call<Void> call, Throwable t) {
                        if (isFinishing() || isDestroyed()) return;
                        setLoading(false);
                        Toast.makeText(RegisterPage.this,
                                "Cannot reach server. Check your internet connection.",
                                Toast.LENGTH_LONG).show();
                    }
                });
    }

    /** 409 = already used, 400 = the server did not accept a value. Both name the field. */
    private void showServerProblem(ApiErrors.Problem p, int code) {
        String message = p.message;
        switch (p.field) {
            case "name":
                tilName.setError(message.isEmpty() ? "This name is already taken" : message);
                etName.requestFocus();
                break;
            case "phone":
                tilPhone.setError(message.isEmpty() ? "This number is already registered" : message);
                etPhone.requestFocus();
                break;
            case "password":
                tilPassword.setError(message.isEmpty() ? "This password was not accepted" : message);
                etPassword.requestFocus();
                break;
            case "email":
                tilEmail.setError(message.isEmpty() ? "This email is already registered" : message);
                etEmail.requestFocus();
                break;
            default:
                if (code == 409) {
                    tilEmail.setError("This email is already registered");
                    etEmail.requestFocus();
                } else {
                    Toast.makeText(this, message.isEmpty() ? "Please check your details" : message,
                            Toast.LENGTH_LONG).show();
                }
        }
    }

    private void setLoading(boolean loading) {
        btnRegister.setEnabled(!loading);
        btnRegister.setText(loading ? "CREATING ACCOUNT..." : "REGISTER");
    }
}
