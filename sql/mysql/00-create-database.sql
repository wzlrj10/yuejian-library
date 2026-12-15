-- Run as a MySQL administrator on 127.0.0.1:3306.
-- First setup only: MySQL prints the generated application password once.
CREATE DATABASE IF NOT EXISTS campus_library
    CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

CREATE USER 'campus_library_app'@'127.0.0.1' IDENTIFIED BY RANDOM PASSWORD;
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, DROP, INDEX, REFERENCES
    ON `campus\_library`.* TO 'campus_library_app'@'127.0.0.1';
