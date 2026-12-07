package io.github.forgestead.db;

import org.springframework.beans.BeanUtils;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
import org.springframework.jdbc.core.RowMapper;

import java.beans.PropertyDescriptor;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * JavaBean 행 매퍼: 컬럼 snake_case → 프로퍼티 camelCase. SQLite 저장 형식(03 §7.1·§7.2)을 Java 타입으로 되돌린다
 * (날짜 TEXT → OffsetDateTime, 불리언 0/1 → boolean). 없는 컬럼·프로퍼티는 건너뛴다.
 */
public final class Rows {

    private Rows() {
    }

    public static <T> RowMapper<T> of(Class<T> type) {
        Map<String, PropertyDescriptor> props = new HashMap<>();
        for (PropertyDescriptor pd : BeanUtils.getPropertyDescriptors(type)) {
            if (pd.getWriteMethod() != null) {
                props.put(pd.getName().toLowerCase(Locale.ROOT), pd);
            }
        }
        return (rs, rowNum) -> {
            T bean = BeanUtils.instantiateClass(type);
            BeanWrapper bw = PropertyAccessorFactory.forBeanPropertyAccess(bean);
            ResultSetMetaData md = rs.getMetaData();
            for (int i = 1; i <= md.getColumnCount(); i++) {
                String key = md.getColumnLabel(i).replace("_", "").toLowerCase(Locale.ROOT);
                PropertyDescriptor pd = props.get(key);
                if (pd != null) {
                    bw.setPropertyValue(pd.getName(), read(rs, i, pd.getPropertyType()));
                }
            }
            return bean;
        };
    }

    /** 컬럼 값을 요구 타입으로 읽는다(NULL 은 null — 원시형 프로퍼티에는 넣지 않는다). */
    static Object read(ResultSet rs, int i, Class<?> t) throws SQLException {
        if (t == OffsetDateTime.class) {
            return Dates.parse(rs.getString(i));
        }
        if (t == String.class) {
            return rs.getString(i);
        }
        if (t == long.class || t == Long.class) {
            long v = rs.getLong(i);
            if (rs.wasNull()) {
                return t.isPrimitive() ? (Object) 0L : null;
            }
            return v;
        }
        if (t == int.class || t == Integer.class) {
            int v = rs.getInt(i);
            if (rs.wasNull()) {
                return t.isPrimitive() ? (Object) 0 : null;
            }
            return v;
        }
        if (t == boolean.class || t == Boolean.class) {
            int v = rs.getInt(i);
            if (rs.wasNull()) {
                return t.isPrimitive() ? (Object) Boolean.FALSE : null;
            }
            return v != 0;
        }
        return rs.getObject(i);
    }

    /** 불리언 바인딩 값(03 §7.1: 0/1). */
    public static int bit(boolean b) {
        return b ? 1 : 0;
    }

    public static Integer bit(Boolean b) {
        return b == null ? null : bit(b.booleanValue());
    }
}
