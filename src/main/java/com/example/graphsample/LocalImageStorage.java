package com.example.graphsample;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * ローカルのフォルダーに画像を保存する {@link ImageStorage}。
 * キーをフォルダーからの相対パスとして保存する (途中のフォルダーは作る)。
 */
public final class LocalImageStorage implements ImageStorage {

    private final Path baseDir;

    /**
     * LocalImageStorage を生成する。
     *
     * @param baseDir 保存先のフォルダー (無ければ保存時に作る)
     */
    public LocalImageStorage(Path baseDir) {
        this.baseDir = baseDir.toAbsolutePath().normalize();
    }

    /**
     * キーを保存先のフォルダーからの相対パスとして、データをファイルに保存する。
     *
     * @param key  保存先のフォルダーからの相対パス (区切りは {@code /})
     * @param data 保存するデータ
     * @return 保存したファイルの絶対パス
     * @throws IllegalArgumentException キーが保存先のフォルダーの外を指す場合
     * @throws UncheckedIOException ファイルの保存に失敗した場合
     */
    @Override
    public String save(String key, byte[] data) {
        Path file = baseDir.resolve(key).normalize();
        if (!file.startsWith(baseDir)) {
            throw new IllegalArgumentException("保存先のフォルダーの外を指すキーは使えません: " + key);
        }
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return file.toString();
    }
}
