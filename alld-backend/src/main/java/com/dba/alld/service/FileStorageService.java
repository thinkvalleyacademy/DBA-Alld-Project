package com.dba.alld.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Objects;

/**
 * Stores uploaded files on local disk under {@code <app.upload.base-path>/upload/<folder>/<file>}
 * and returns the DB path {@code upload/<folder>/<file>} (served by FileController at /files/...).
 *
 * Local disk is the only copy the app reads or writes. The off-box copy to OCI Object
 * Storage is done by a nightly rclone job on the server, so uploads no longer wait on
 * the bucket and the app doesn't carry the AWS SDK.
 */
@Service
public class FileStorageService {

    private static final Logger log = LoggerFactory.getLogger(FileStorageService.class);

    @Value("${app.upload.base-path}")
    private String uploadDir;

    /** Saves a file under a time-based name (e.g. 1765450000000-photo.jpg). */
    public String uploadImage(MultipartFile file, String folder) throws IOException {
        log.info("Image upload request received | folder={}", folder);

        if (file == null || file.isEmpty()) {
            log.warn("Empty file upload attempted | folder={}", folder);
            return null;
        }

        String extension = extractExtension(Objects.requireNonNull(file.getOriginalFilename()));
        String fileName = System.currentTimeMillis() + getSuffixByType(folder) + extension;

        store(file, folder, fileName);
        return "upload/" + folder + "/" + fileName;
    }

    /**
     * Saves a member document under a fixed per-member name (e.g. POR00014240-photo.png),
     * replacing any earlier upload with the same name. Returns {@code existingDbPath}
     * unchanged when no file was sent.
     */
    public String uploadMemberImage(MultipartFile file, String folder, String memberId, String existingDbPath) throws IOException {
        log.info("uploadMemberImage | folder={} | memberId={}", folder, memberId);

        if (file == null || file.isEmpty()) {
            return existingDbPath;
        }

        String fileName = sanitizeMemberId(memberId) + getSuffixByType(folder)
                + extractExtension(file.getOriginalFilename());

        store(file, folder, fileName);
        return "upload/" + folder + "/" + fileName;
    }

    /** Deletes the local file for a DB path like {@code upload/public-notices/123.jpg}. */
    public void deleteByDbPath(String dbPath) {
        if (dbPath == null || dbPath.isBlank()) {
            return;
        }
        String key = dbPath.startsWith("upload/") ? dbPath.substring("upload/".length()) : dbPath;
        try {
            Path uploadRoot = uploadRoot();
            Path localFile = uploadRoot.resolve(key).normalize();
            if (!localFile.startsWith(uploadRoot)) {
                log.warn("Refusing to delete outside upload dir | dbPath={}", dbPath);
                return;
            }
            boolean deleted = Files.deleteIfExists(localFile);
            log.info("Delete file | dbPath={} | deleted={}", dbPath, deleted);
        } catch (Exception e) {
            log.warn("Failed deleting file | dbPath={} | reason={}", dbPath, e.getMessage());
        }
    }

    private void store(MultipartFile file, String folder, String fileName) throws IOException {
        Path uploadRoot = uploadRoot();
        Path targetDir = uploadRoot.resolve(folder).normalize();
        Path targetFile = targetDir.resolve(fileName).normalize();
        if (!targetFile.startsWith(uploadRoot)) {
            throw new IOException("Invalid upload path: " + folder + "/" + fileName);
        }

        try {
            Files.createDirectories(targetDir);
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, targetFile, StandardCopyOption.REPLACE_EXISTING);
            }
            log.info("Saved file locally | path={}", targetFile);
        } catch (IOException e) {
            log.error("Local storage failed | folder={} | fileName={} | reason={}", folder, fileName, e.getMessage());
            throw new IOException("Local storage failed", e);
        }
    }

    private Path uploadRoot() {
        return Paths.get(uploadDir).resolve("upload").toAbsolutePath().normalize();
    }

    private String getSuffixByType(String type) {
        return switch (type) {
            case "photos" -> "-photo";
            case "bc_of_up_photo" -> "-bc";
            case "affidavit" -> "-affidavit";
            case "qrcode" -> "-qrcode";
            default -> "";
        };
    }

    private String extractExtension(String originalName) {
        if (originalName == null) {
            return "";
        }
        int dotIndex = originalName.lastIndexOf('.');
        return dotIndex > 0 ? originalName.substring(dotIndex) : "";
    }

    private String sanitizeMemberId(String memberId) {
        if (memberId == null || memberId.isBlank()) {
            return "member";
        }
        return memberId.replaceAll("[^A-Za-z0-9_-]", "_");
    }
}
