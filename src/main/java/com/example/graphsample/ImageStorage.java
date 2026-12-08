package com.example.graphsample;

/**
 * 取得した画像の保存先。
 *
 * <p>保存先の中での相対パス (キー。区切りは {@code /}) を受け取って保存し、保存した場所を返す。
 * キーはオブジェクトストレージのキーとしてもそのまま使える形にする。
 * 保存先を変える場合 (オブジェクトストレージなど) は、このインターフェースの実装を追加する。
 */
public interface ImageStorage {

    /**
     * データを保存する。同じキーで既に保存されている場合は上書きする。
     *
     * @param key  保存先の中での相対パス (例: {@code channels/{チーム ID}/{チャネル ID}/{メッセージ ID}-1.jpeg})
     * @param data 保存するデータ
     * @return 保存した場所 (ローカルならファイルのパス、オブジェクトストレージなら URL など)
     * @throws java.io.UncheckedIOException 保存に失敗した場合
     */
    String save(String key, byte[] data);
}
