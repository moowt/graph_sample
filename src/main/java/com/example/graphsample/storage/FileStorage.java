package com.example.graphsample.storage;

import java.io.InputStream;

/**
 * 取得したファイル (本文の画像・添付ファイル) の保存先。
 *
 * <p>保存先の中での相対パス (キー。区切りは {@code /}) を受け取って保存し、保存した場所を返す。
 * キーはオブジェクトストレージのキーとしてもそのまま使える形にする。
 * 保存先を変える場合 (オブジェクトストレージなど) は、このインターフェースの実装を追加する。
 * データはストリームで受け取り、ファイル全体をメモリに読み込まずに保存する。
 *
 * <p>保存は、すべて成功するか、何も残さない (途中で失敗した場合に、書きかけのデータや壊れたデータを残さない)。
 * 同じキーで既に保存されているデータは、新しいデータを最後まで受け取れた場合にだけ置き換える。
 */
public interface FileStorage {

    /**
     * データを保存する。同じキーで既に保存されている場合は上書きする。
     * {@code data} は呼び出し側で閉じる。
     *
     * @param key  保存先の中での相対パス (例: {@code attachments/{driveId}/{itemId}/資料.pdf})
     * @param data 保存するデータ
     * @return 保存した場所 (ローカルならファイルのパス、オブジェクトストレージなら URL など)
     * @throws java.io.UncheckedIOException {@code data} の読み込みに失敗した場合 (ダウンロード中の通信エラーなど)
     * @throws FileStorageException 保存先への書き込みに失敗した場合
     */
    String save(String key, InputStream data);
}
