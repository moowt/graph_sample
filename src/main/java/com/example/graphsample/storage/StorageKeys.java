package com.example.graphsample.storage;

/**
 * {@link FileStorage} のキー (保存先の中での相対パス) を組み立てる。
 * キーは {@code /} 区切りで、各部分 (フォルダー名・ファイル名) は OS やストレージで使える文字だけにする。
 */
public final class StorageKeys {

    private StorageKeys() {
    }

    /**
     * キーの各部分を {@code /} でつなぐ。
     *
     * @param segments キーの各部分 (フォルダー名・ファイル名。{@link #safeName} などで変換済みのもの)
     * @return キー
     */
    public static String join(String... segments) {
        return String.join("/", segments);
    }

    /**
     * ID などをキーの一部に使える形にする。英数字と {@code . _ -} 以外を {@code _} に置き換える
     * (チャネル ID・チャット ID に含まれる {@code :} や {@code @} は、OS やストレージによっては使えないため)。
     *
     * @param value 元の文字列
     * @return キーの一部に使える文字列
     */
    public static String safeName(String value) {
        return value.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /**
     * ファイル名をキーの一部に使える形にする。日本語などはそのまま残し、パスの区切りや OS で使えない記号・制御文字を {@code _} に置き換える。
     *
     * @param name ファイル名 (null・空なら "file")
     * @return キーの一部に使えるファイル名
     */
    public static String safeFileName(String name) {
        if (name == null || name.isBlank()) {
            return "file";
        }
        String safe = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        return safe.isEmpty() || safe.equals(".") || safe.equals("..") ? "file" : safe;
    }
}
