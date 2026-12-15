package com.example.graphsample.storage;

/**
 * 保存先 ({@link FileStorage}) への書き込みに失敗したことを表す例外 (ディスクの空き不足・権限不足など)。
 * 保存するデータ (ダウンロード中のストリーム) の読み込みの失敗とは区別する。
 * 保存先の問題は、どのファイルでも同じように失敗するため、呼び出し側は処理全体を止める。
 */
public class FileStorageException extends RuntimeException {

    /**
     * FileStorageException を生成する。
     *
     * @param message 説明
     * @param cause   原因
     */
    public FileStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
