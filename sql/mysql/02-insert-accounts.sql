-- Set @admin_hash and @temporary_hash to valid BCrypt hashes in this connection first.
-- Use distinct passwords. This file does not reset any existing password.
USE campus_library;
SET NAMES utf8mb4 COLLATE utf8mb4_0900_as_cs;

SET @bcrypt_pattern = '^[$]2[aby][$]1[0-4][$][A-Za-z0-9./]{53}$';
SET @valid_account_hashes = COALESCE(
    CHAR_LENGTH(@admin_hash) = 60
    AND CHAR_LENGTH(@temporary_hash) = 60
    AND REGEXP_LIKE(@admin_hash, @bcrypt_pattern, 'c')
    AND REGEXP_LIKE(@temporary_hash, @bcrypt_pattern, 'c')
    AND CAST(@admin_hash AS BINARY) <> CAST(@temporary_hash AS BINARY), FALSE
);
SET @has_admin = EXISTS (SELECT 1 FROM app_user WHERE role = 'ADMIN');

INSERT INTO app_user (login_name, display_name, password_hash, role)
SELECT incoming.login_name, incoming.display_name,
       CASE WHEN incoming.account_role = 'ADMIN' THEN @admin_hash ELSE @temporary_hash END,
       incoming.account_role
FROM (
    SELECT 'admin' AS login_name, 'System administrator' AS display_name, 'ADMIN' AS account_role
    UNION ALL SELECT 'librarian', '馆员 1', 'LIBRARIAN'
    UNION ALL SELECT 'librarian02', '馆员 2', 'LIBRARIAN'
    UNION ALL SELECT 'librarian03', '馆员 3', 'LIBRARIAN'
    UNION ALL SELECT '20260001', '学生 1', 'STUDENT'
    UNION ALL SELECT '20260002', '学生 2', 'STUDENT'
    UNION ALL SELECT '20260003', '学生 3', 'STUDENT'
    UNION ALL SELECT '20260004', '学生 4', 'STUDENT'
    UNION ALL SELECT '20260005', '学生 5', 'STUDENT'
    UNION ALL SELECT '20260006', '学生 6', 'STUDENT'
    UNION ALL SELECT '20260007', '学生 7', 'STUDENT'
    UNION ALL SELECT '20260008', '学生 8', 'STUDENT'
    UNION ALL SELECT '20260009', '学生 9', 'STUDENT'
    UNION ALL SELECT '20260010', '学生 10', 'STUDENT'
) AS incoming
LEFT JOIN app_user AS existing ON existing.login_name = incoming.login_name
WHERE @valid_account_hashes
  AND existing.id IS NULL
  AND (incoming.account_role <> 'ADMIN' OR NOT @has_admin);

SET @accounts_added = ROW_COUNT();

SELECT @accounts_added AS accounts_added,
       CASE WHEN @valid_account_hashes THEN 'OK'
            ELSE 'No accounts inserted: set both BCrypt hash variables first.'
       END AS result;

SET @admin_hash = NULL, @temporary_hash = NULL;
