package com.example.graphsample.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * ローカルのフォルダーにファイルを保存する {@link FileStorage}。
 * キーをフォルダーからの相対パスとして保存する (途中のフォルダーは作る)。
 *
 * <p>同じフォルダーの一時ファイルに書き、最後まで書けてから名前を変えて置き換える。
 * 途中で失敗した場合は一時ファイルを消すため、書きかけのファイルは残らず、既存のファイルも壊さない。
 */
public final class LocalFileStorage implements FileStorage {

    /** 書き込みのバッファーの大きさ。 */
    private static final int BUFFER_SIZE = 64 * 1024;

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
     * @throws UncheckedIOException {@code data} の読み込みに失敗した場合 (ダウンロード中の通信エラーなど)
     * @throws FileStorageException ファイルの書き込みに失敗した場合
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
        Path temp = createTempFile(file);
        try {
            copy(data, temp);
            replace(temp, file);
        } finally {
            deleteQuietly(temp); // 置き換えに成功していれば、一時ファイルはもう無い
        }
        return file.toString();
    }

    /** 保存先と同じフォルダーに一時ファイルを作る (名前の変更で置き換えられるように、同じフォルダーに置く)。 */
    private static Path createTempFile(Path file) {
        try {
            Files.createDirectories(file.getParent());
            return Files.createTempFile(file.getParent(), ".tmp-", ".part");
        } catch (IOException e) {
            throw new FileStorageException("一時ファイルを作れません: " + file.getParent(), e);
        }
    }

    /**
     * {@code data} を {@code temp} に書き込む。
     * 読み込みの失敗は {@link #read} が {@link UncheckedIOException} にするため、ここで捕まえる {@link IOException} は
     * 書き込み (ファイルを開く・書く・閉じる) の失敗だけになる。
     */
    private static void copy(InputStream data, Path temp) {
        try (OutputStream out = Files.newOutputStream(temp)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            int n;
            while ((n = read(data, buffer)) != -1) {
                out.write(buffer, 0, n);
            }
        } catch (IOException e) {
            throw new FileStorageException("ファイルに書き込めません: " + temp, e);
        }
    }

    /** {@code data} から読み込む。失敗は (書き込みの失敗と区別するため) {@link UncheckedIOException} にする。 */
    private static int read(InputStream data, byte[] buffer) {
        try {
            return data.read(buffer);
        } catch (IOException e) {
            throw new UncheckedIOException("データの読み込みに失敗しました", e);
        }
    }

    /**
     * 一時ファイルの名前を変えて、保存先のファイルを置き換える。
     *
     * <p>通常は不可分な移動 ({@code ATOMIC_MOVE}) で置き換える。保存先のファイルは「前回の内容」か「今回の内容」の
     * どちらかで、置き換えの途中の状態 (ファイルが無い・書きかけ) になることがない。
     *
     * <p>ファイルシステムが不可分な移動に対応していない場合 ({@link AtomicMoveNotSupportedException}。
     * 一部のネットワークドライブなど) は、通常の移動で置き換える。この場合は不可分ではない (OS によっては、既存のファイルを
     * 消してから名前を変える) ため、その間に失敗すると、保存先のファイルが無い状態になりうる (書きかけのファイルが残ることはない)。
     * 置き換えられなかった場合は {@link FileStorageException} を投げ、一時ファイルは呼び出し側 ({@link #save}) が消す。
     */
    private static void replace(Path temp, Path file) {
        try {
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                // 不可分な移動に対応していないファイルシステム: 通常の移動で置き換える (不可分ではない)
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            // 名前を変えられなかった (保存先のファイルが使用中・権限がないなど)。一時ファイルは save が消す
            throw new FileStorageException("ファイルを置き換えられません: " + file, e);
        }
    }

    /** ファイルがあれば消す。消せなくても例外にしない (元の例外を優先する)。 */
    private static void deleteQuietly(Path temp) {
        try {
            Files.deleteIfExists(temp);
        } catch (IOException e) {
            System.err.println("一時ファイルを消せませんでした: " + temp);
        }
    }
}
