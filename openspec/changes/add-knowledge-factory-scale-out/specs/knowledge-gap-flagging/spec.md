# Spec Delta

## ADDED Requirements

### Requirement: 缺口标记携带业务域标识

缺口标记 SHALL 携带其所属业务域标识。未指定业务域的上报 SHALL 归入缺省域。
业务域标识 SHALL 在上报时确定，SHALL NOT 在策展时推断。

#### Scenario: 上报时未指定业务域则归入缺省域

- **WHEN** 一条缺口标记在未指定业务域的情况下被上报
- **THEN** 该标记的业务域标识为缺省域

#### Scenario: 标记可按业务域查询

- **WHEN** 按业务域查询缺口标记
- **THEN** 返回该域下的标记
- **AND** 不返回其他域的标记

### Requirement: 跨域标记不参与同一组归纳

策展 SHALL NOT 把不同业务域的标记归入同一组。分组 SHALL 先按业务域隔离，
SHALL NOT 仅按主题分组。

#### Scenario: 同主题跨域标记不被分到同一组

- **WHEN** 两个不同业务域的标记主题相同
- **THEN** 它们不被归入同一策展组

#### Scenario: 同域同主题标记仍归入同一组

- **WHEN** 同一业务域内两条标记主题相同
- **THEN** 它们被归入同一策展组
