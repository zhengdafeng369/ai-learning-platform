package com.ai.learning.framework.handler;

import com.ai.learning.framework.util.AesUtil;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * 敏感字段加解密 TypeHandler：写入时用 AES 加密，读取时自动解密。
 * <p>
 * 用法是在实体字段上声明 {@code @TableField(typeHandler = EncryptTypeHandler.class)}，
 * 数据库里保存的是密文。由此带来两点约束：
 * <ul>
 *   <li>加密后无法在 SQL 中做等值比较、模糊查询或排序，需要按手机号/身份证检索时应另存哈希列；</li>
 *   <li>直接用 SQL 脚本或其它客户端读表只能看到密文，排查数据必须经过本应用解密。</li>
 * </ul>
 * 解密失败会抛出运行时异常而不是返回 null，避免把「解不开」误当成「没有值」，
 * 密钥变更后需先完成数据重加密再上线。
 */
public class EncryptTypeHandler extends BaseTypeHandler<String> {

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType) throws SQLException {
        try {
            ps.setString(i, AesUtil.encrypt(parameter));
        } catch (Exception e) {
            throw new SQLException("加密失败", e);
        }
    }

    @Override
    public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
        String value = rs.getString(columnName);
        return decrypt(value);
    }

    @Override
    public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        String value = rs.getString(columnIndex);
        return decrypt(value);
    }

    @Override
    public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        String value = cs.getString(columnIndex);
        return decrypt(value);
    }

    private String decrypt(String value) {
        if (value == null) return null;
        try {
            return AesUtil.decrypt(value);
        } catch (Exception e) {
            throw new RuntimeException("解密失败", e);
        }
    }
}