package com.atleta.demo.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * DTO para la autenticación de atletas.
 * Contiene las credenciales necesarias para el login.
 */
public class LoginRequest {

    /**
     * Identificador de inicio de sesión: correo o alias deportivo. Se conserva
     * el nombre JSON histórico `email` para los clientes existentes.
     */
    @NotBlank(message = "El identificador es obligatorio")
    @Size(max = 1024, message = "El identificador no es válido")
    private String email;

    /**
     * Contraseña del atleta
     */
    @NotBlank(message = "La contraseña es obligatoria")
    @Size(max = 1000, message = "La contraseña no es válida")
    private String password;

    // Constructors
    public LoginRequest() {
    }

    public LoginRequest(String email, String password) {
        this.email = email;
        this.password = password;
    }

    // Getters and Setters
    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    @Override
    public String toString() {
        return "LoginRequest{[redacted]}";
    }
}