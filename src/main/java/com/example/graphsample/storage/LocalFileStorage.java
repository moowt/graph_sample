package com.example.graphsample.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * ローカルのフォルダーにファイルを保存する {@link FileStorage}。
 * キーをフォルダーからの相対パスとして保存する (途中のフォルダーは作る)。
 */
public final class LocalFileStorage implements FileStorage {

    private final Path baseDir;

    /**
     * LocalFileStorage を生成する。
     *
     * @param baseDir 保存先のフォルダー (無ければ保存時に作る)
     */
    public LocalFileStorage(Path baseDir) {
        this.baseDir = baseDir.toAbsolutePath().normalize();
    }

    /**
     * キーを保存先のフォルダーからの相対パスとして、データをファイルに保存する。
     *
     * @param key  保存先のフォルダーからの相対パス (区切りは {@code /})
     * @param data 保存するデータ (呼び出し側で閉じる)
     * @return 保存したファイルの絶対パス
     * @throws IllegalArgumentException キーが保存先のフォルダーの外を指す場合
     * @throws IllegalStateException キーをファイルのパスにできない場合 (OS の文字コードで扱えない文字を含むなど)
     * @throws UncheckedIOException ファイルの保存に失敗した場合
     */
    @Override
    public String save(String key, InputStream data) {
        Path file;
        try {
            file = baseDir.resolve(key).normalize();
        } catch (InvalidPathException e) {
            // 日本語のファイル名などは、OS のロケール (文字コード) が UTF-8 でないと Java がパスにできない
            throw new IllegalStateException("ファイル名をパスにできません。OS のロケールが UTF-8 か確認してください"
                    + " (例: LANG=C.UTF-8): " + key, e);
        }
        if (!file.startsWith(baseDir)) {
            throw new IllegalArgumentException("保存先のフォルダーの外を指すキーは使えません: " + key);
        }
        try {
            Files.createDirectories(file.getParent());
            Files.copy(data, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return file.toString();
    }
}
