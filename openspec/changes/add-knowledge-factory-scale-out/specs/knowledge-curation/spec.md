# Spec Delta

## ADDED Requirements

### Requirement: 策展按业务域隔离分组

策展 SHALL 在分组时先按业务域隔离标记，SHALL NOT 把不同业务域的标记归入同一组。
分组键 SHALL 由业务域与主题共同构成。

#### Scenario: 跨域同名主题不归入同一组

- **WHEN** 两个不同业务域的标记主题相同
- **THEN** 它们被归入不同的策展组

#### Scenario: 同域同名主题归入同一组

- **WHEN** 同一业务域内两条标记主题相同
- **THEN** 它们被归入同一策展组

#### Scenario: 单域部署行为不变

- **WHEN** 所有标记都属于缺省域
- **THEN** 分组结果与未引入业务域时一致
