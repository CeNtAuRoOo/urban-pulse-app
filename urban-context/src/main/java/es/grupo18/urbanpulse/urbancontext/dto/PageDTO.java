package es.grupo18.urbanpulse.urbancontext.dto;

import java.util.List;

public class PageDTO<T> {
    private List<T> content;
    private long total;
    private int pageSize;
    private int page;

    public PageDTO() {}

    public PageDTO(List<T> content, long total, int pageSize) {
        this(content, total, pageSize, 0);
    }

    public PageDTO(List<T> content, long total, int pageSize, int page) {
        this.content = content;
        this.total = total;
        this.pageSize = pageSize;
        this.page = page;
    }

    public List<T> getContent() { return content; }
    public void setContent(List<T> content) { this.content = content; }
    public long getTotal() { return total; }
    public void setTotal(long total) { this.total = total; }
    public int getPageSize() { return pageSize; }
    public void setPageSize(int pageSize) { this.pageSize = pageSize; }
    public int getPage() { return page; }
    public void setPage(int page) { this.page = page; }
}