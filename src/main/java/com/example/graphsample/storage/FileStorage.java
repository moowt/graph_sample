package com.example.graphsample.storage;

import java.io.InputStream;

/**
 * 取得したファイル (本文の画像・添付ファイル) の保存先。
 *
 * <p>保存先の中での相対パス (キー。区切りは {@code /}) を受け取って保存し、保存した場所を返す。
 * キーはオブジェクトストレージのキーとしてもそのまま使える形にする。
 * 保存先を変える場合 (オブジェクトストレージなど) は、このインターフェースの実装を追加する。
 * データはストリームで受け取り、ファイル全体をメモリに読み込まずに保存する。
 */
public interface FileStorage {

    /**
     * データを保存する。同じキーで既に保存されている場合は上書きする。
     * {@code data} は呼び出し側で閉じる。
     *
     * @param key  保存先の中での相対パス (例: {@code attachments/{driveId}/{itemId}/資料.pdf})
     * @param data 保存するデータ
     * @return 保存した場所 (ローカルならファイルのパス、オブジェクトストレージなら URL など)
     * @throws java.io.UncheckedIOException 保存に失敗した場合
     */
    String save(String key, InputStream data);
}
