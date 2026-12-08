-- ============================================================
-- mcp-nutrition 最小化初始化脚本（可开源）
-- ============================================================
-- 用途：让 mcp-nutrition 在一键启动（本地 / 外部 docker 环境）场景下
--       能连上本地 MySQL 并跑起来，避免因「库/表不存在」而报错。
--
-- 生效方式（docker compose 一键启动）：
--   本文件由 deploy/infra/docker-compose.yml 挂载到 mysql 容器的
--   /docker-entrypoint-initdb.d/ 下，在【数据卷首次初始化】时自动执行。
--   若 MySQL 数据卷已存在（非首次），请执行
--     docker compose down -v && docker compose up -d
--   重建以使初始化脚本重新生效，或手动在 MySQL 中执行本文件。
-- ============================================================

CREATE DATABASE IF NOT EXISTS yunxi_nutrition
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

USE yunxi_nutrition;

-- 菜品主表（DishQueryService / SchoolDishSyncRunner / 同步管道共用）
CREATE TABLE IF NOT EXISTS dish_library (
  id          BIGINT       PRIMARY KEY                  COMMENT '菜品 ID',
  name        VARCHAR(255)                              COMMENT '菜品名称',
  type        VARCHAR(64)                               COMMENT '菜品类型',
  school_id   BIGINT                                    COMMENT '所属学校 ID',
  deleted     TINYINT      DEFAULT 0                    COMMENT '逻辑删除标记：0 正常，1 已删除',
  update_time DATETIME                                  COMMENT '最后更新时间'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '菜品主表';

-- 菜品 <-> 食材关联（含用量 dosage，单位克）
CREATE TABLE IF NOT EXISTS dish_food_ingredient (
  id      BIGINT PRIMARY KEY                            COMMENT '关联记录 ID',
  dish_id BIGINT                                        COMMENT '菜品 ID',
  fi_id   BIGINT                                        COMMENT '食材 ID',
  dosage  DOUBLE                                        COMMENT '食材用量（克）'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '菜品与食材关联表';

-- 食材主数据
CREATE TABLE IF NOT EXISTS food_ingredient (
  id            BIGINT       PRIMARY KEY                COMMENT '食材 ID',
  name          VARCHAR(255)                            COMMENT '食材名称',
  main_class_id BIGINT                                  COMMENT '食材主分类 ID',
  sub_class_id  BIGINT                                  COMMENT '食材子分类 ID',
  deleted       TINYINT      DEFAULT 0                  COMMENT '逻辑删除标记：0 正常，1 已删除',
  update_time   DATETIME                                COMMENT '最后更新时间'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '食材主数据表';

-- 食材营养成分（nutrient_content 按每 100g 计）
CREATE TABLE IF NOT EXISTS food_ingredient_nutrient (
  fi_id           BIGINT                                COMMENT '食材 ID',
  nutrient_id     BIGINT                                COMMENT '营养素 ID',
  nutrient_content DOUBLE                               COMMENT '每 100 克食材中该营养素含量'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '食材营养成分表';

-- 营养素字典
CREATE TABLE IF NOT EXISTS nutrient (
  id   BIGINT       PRIMARY KEY                         COMMENT '营养素 ID',
  name VARCHAR(255)                                     COMMENT '营养素名称',
  unit VARCHAR(32)                                      COMMENT '计量单位（如 g / mg）'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '营养素字典';

-- 菜品分类
CREATE TABLE IF NOT EXISTS dish_class (
  id      BIGINT       PRIMARY KEY                      COMMENT '菜品分类 ID',
  name    VARCHAR(255)                                  COMMENT '分类名称',
  pid     BIGINT                                        COMMENT '父分类 ID（顶层为 0 或 NULL）',
  remark  VARCHAR(512)                                  COMMENT '备注说明',
  deleted TINYINT      DEFAULT 0                        COMMENT '逻辑删除标记：0 正常，1 已删除'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '菜品分类表';

-- 食材分类映射（主类/子类）
CREATE TABLE IF NOT EXISTS food_ingredient_class (
  id      BIGINT PRIMARY KEY                            COMMENT '映射记录 ID',
  main_id BIGINT                                        COMMENT '主分类 ID',
  sub_id  BIGINT                                        COMMENT '子分类 ID',
  deleted TINYINT DEFAULT 0                             COMMENT '逻辑删除标记：0 正常，1 已删除'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '食材主子分类映射表';

CREATE TABLE IF NOT EXISTS food_ingredient_main_class (
  id      BIGINT       PRIMARY KEY                      COMMENT '食材主分类 ID',
  name    VARCHAR(255)                                  COMMENT '主分类名称',
  deleted TINYINT      DEFAULT 0                        COMMENT '逻辑删除标记：0 正常，1 已删除'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '食材主分类表';

CREATE TABLE IF NOT EXISTS food_ingredient_sub_class (
  id      BIGINT       PRIMARY KEY                      COMMENT '食材子分类 ID',
  name    VARCHAR(255)                                  COMMENT '子分类名称',
  deleted TINYINT      DEFAULT 0                        COMMENT '逻辑删除标记：0 正常，1 已删除'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '食材子分类表';

-- 营养标准
CREATE TABLE IF NOT EXISTS nutrient_standard (
  id        BIGINT       PRIMARY KEY                    COMMENT '营养标准 ID',
  code      VARCHAR(64)                                 COMMENT '标准编码',
  name      VARCHAR(255)                                COMMENT '标准名称',
  age_group VARCHAR(64)                                 COMMENT '适用年龄段',
  region    VARCHAR(64)                                 COMMENT '适用地区',
  deleted   TINYINT      DEFAULT 0                      COMMENT '逻辑删除标记：0 正常，1 已删除'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '营养标准表';

-- 营养标准明细（各营养素推荐摄入量）
CREATE TABLE IF NOT EXISTS nutrient_standard_dcn (
  id                           BIGINT       PRIMARY KEY  COMMENT '标准明细 ID',
  ns_id                        BIGINT                    COMMENT '营养标准 ID',
  nsc_id                       BIGINT                    COMMENT '就餐人群 ID',
  n_id                         BIGINT                    COMMENT '营养素 ID',
  all_recommend_qty            DOUBLE                    COMMENT '全天推荐摄入量',
  intake_suitable_suggestion   VARCHAR(512)              COMMENT '适宜摄入量建议',
  intake_low_suggestion        VARCHAR(512)              COMMENT '摄入不足建议',
  intake_high_suggestion       VARCHAR(512)              COMMENT '摄入过量建议'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '营养标准明细表';

-- 就餐人群
CREATE TABLE IF NOT EXISTS nutritional_standard_dining_crowd (
  id   BIGINT       PRIMARY KEY                         COMMENT '就餐人群 ID',
  name VARCHAR(255)                                     COMMENT '人群名称（如学龄儿童、老年人）'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '就餐人群表';

-- 评分指标明细 / 类别
CREATE TABLE IF NOT EXISTS cook_book_score_index_detail (
  id            BIGINT       PRIMARY KEY                COMMENT '评分指标明细 ID',
  index_name    VARCHAR(255)                            COMMENT '指标名称',
  index_ratio   DOUBLE                                  COMMENT '指标权重占比',
  index_class_id BIGINT                                 COMMENT '所属指标类别 ID'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '菜谱评分指标明细表';

CREATE TABLE IF NOT EXISTS cook_book_score_index_class (
  id          BIGINT       PRIMARY KEY                  COMMENT '评分指标类别 ID',
  index_class VARCHAR(255)                              COMMENT '类别名称',
  index_ratio DOUBLE                                    COMMENT '类别权重占比',
  dimension   VARCHAR(64)                               COMMENT '所属评分维度'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '菜谱评分指标类别表';

-- 同步游标表（SyncCursorRepository 启动时也会 CREATE TABLE IF NOT EXISTS，此处一并建好以防万一）
CREATE TABLE IF NOT EXISTS sync_cursor (
  pipeline_name VARCHAR(128) PRIMARY KEY                COMMENT '同步管道名称',
  cursor_value  LONGTEXT                                COMMENT '游标值（上次同步位点）',
  synced_rows   BIGINT                                  COMMENT '已同步行数',
  updated_at    DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '同步游标表';
